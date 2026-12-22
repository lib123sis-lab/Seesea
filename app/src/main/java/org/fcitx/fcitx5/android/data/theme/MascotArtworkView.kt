// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import android.content.BroadcastReceiver
import org.fcitx.fcitx5.android.data.prefs.PowerSavePrefs
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.R
import timber.log.Timber
import java.util.Calendar
import kotlin.math.sin
import org.fcitx.fcitx5.android.data.theme.CharacterScenePolicy.Scene
import org.fcitx.fcitx5.android.utils.MainThreadBudget

/** Shared on-demand atlases; idle gestures change actual artwork frames. */
class MascotArtworkView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    enum class Pose { Standing, Waving, Typing, Writing, Translation, Headphones, Sleeping, Blink }
    companion object {
        internal fun trimAtlases() = MascotAtlasCache.trimAtlases()
        private val main = Handler(Looper.getMainLooper())

        /**
         * Reactions worth decoding before the first tap. Tap presets, dispatched feedback and the
         * idle-life scenes are all covered; exotic reactions picked by "Random" still auto-play
         * once their decode lands (see [dispatchAction]).
         */
        private val tapPreloadActions = listOf(
            // Cold poses first: the cache keeps the newest entries, and the end of this list is the
            // tap presets that must survive an eviction pass.
            CharacterActionPolicy.Action.TYPING,
            CharacterActionPolicy.Action.WRITING,
            CharacterActionPolicy.Action.READING,
            CharacterActionPolicy.Action.CLIPBOARD,
            CharacterActionPolicy.Action.TRANSLATING,
            CharacterActionPolicy.Action.RESTING,
            CharacterActionPolicy.Action.CONFUSED,
            CharacterActionPolicy.Action.CELEBRATION,
            CharacterActionPolicy.Action.WARNING,
            CharacterActionPolicy.Action.SUCCESS,
            CharacterActionPolicy.Action.THINKING,
            CharacterActionPolicy.Action.FOCUSED,
            CharacterActionPolicy.Action.WELCOME
        )
    }
    var family: Int? = null
        set(value) { require(value == null || value in 0..3); field = value; refresh() }
    var pose = Pose.Standing
        set(value) { field = value; stopMotion(); reconcileMotion(); reconcileClock(); invalidate() }
    var animateScene = false
        set(value) { field = value; reconcileMotion() }
    var requiresInputSession = false
        set(value) { field = value; reconcileMotion() }
    var hideWhenOriginal = false
        set(value) { field = value; refresh() }
    var lifeScenesEnabled = false
        set(value) { field=value; refresh(); reconcileClock() }
    var useSharedScene = false
        set(value) {
            if (field == value) return
            if (isAttachedToWindow) SharedCharacterScenes.remove(sharedListener)
            field = value
            if (isAttachedToWindow && value) SharedCharacterScenes.add(sharedListener)
            if (isAttachedToWindow) reconcileMotion()
        }
    var hostActive = true
        set(value) { field=value; if(isAttachedToWindow){reconcileMotion();reconcileClock()} }
    var onSceneChanged:((String)->Unit)?=null
    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    private val painter = MascotFramePainter(this, ::nudgeOffsetPx)
    private var scheduled = false
    private var eligible = false
    private var stepIndex = 0
    private var temporaryPose: Pose? = null

    // The atlas only ships still frames, so a pose swap is faded for a beat instead of cut.
    private var blendFrom: Pose? = null
    private var blendAt = 0L
    private val blendMs = 140L
    private fun applyPose(next: Pose?) {
        val current = temporaryPose ?: basePose()
        if (next != current) { blendFrom = current; blendAt = SystemClock.uptimeMillis() }
        temporaryPose = next
        invalidate()
    }

    private var directFeedback=false
    private var currentScene=Scene.REST
    private var clockRegistered=false
    private val clockChanged=object:BroadcastReceiver() {
        override fun onReceive(context:Context?,intent:Intent?) { reconcileMotion();reconcileClock() }
    }
    private val clockTick=Runnable { reconcileMotion();reconcileClock() }
    private val feedbackEnd = Runnable {
        removeCallbacks(feedbackStep)
        feedbackSteps = emptyList(); feedbackIndex = 0
        directFeedback=false
        temporaryPose = null
        reconcileMotion()
    }
    private val sharedListener = object : SharedCharacterScenes.Listener {
        override fun onActivityChanged() { reconcileMotion() }
        override fun onFeedback(feedback: CharacterCoordinator.Feedback) {
            playGesture(feedback.name)
        }
        override fun onAction(action: CharacterActionPolicy.Action) { playAction(action) }
        override fun onFeedbackCleared() {
            removeCallbacks(feedbackEnd)
            directFeedback = false
            temporaryPose = null
            reconcileMotion()
        }
    }

    // Extension artwork (theme/ext/v1): one event pose or one eight-frame sheet, always short-lived.
    private var actionPose: Bitmap? = null
    private var actionSheet: CharacterExtensionAssets.Sheet? = null
    private var actionStart = 0L
    private var actionLoopMs = 0L

    // Tap responsiveness: the nudge is drawn on the very next frame; if the action sheet is still
    // decoding, the request is queued and replayed instead of being silently dropped.
    private var tapRequest = 0
    private var tapAtMs = 0L
    private var nudgeStart = 0L
    private var nudgeEnd = 0L
    private var nudgeLoggedAt = 0L
    private val preloadTask = Runnable { preloadCharacterArtwork() }
    private val nudgeTick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            if (nudgeLoggedAt > 0L) {
                val latency = (now - nudgeLoggedAt).coerceAtLeast(0L)
                nudgeLoggedAt = 0L
                Timber.d("mascot tap→first feedback frame: %d ms", latency)
                MainThreadBudget.record("mascot.tap.firstFrame", latency * 1_000_000L)
            }
            if (nudgeOffsetPx() > 0f) {
                invalidate()
                postOnAnimation(this)
            } else {
                // One clean frame so the sink cannot stay frozen at a fractional offset.
                invalidate()
            }
        }
    }

    private fun nudgeFeedback() {
        val now = SystemClock.uptimeMillis()
        nudgeStart = now
        nudgeEnd = now + 140L
        nudgeLoggedAt = now
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        invalidate()
        removeCallbacks(nudgeTick)
        postOnAnimation(nudgeTick)
    }

    /** Subtle downward sink (3 % of the view height) on the frame right after a tap. */
    private fun nudgeOffsetPx(): Float {
        if (nudgeStart <= 0L) return 0f
        val span = (nudgeEnd - nudgeStart).coerceAtLeast(1L)
        val t = ((SystemClock.uptimeMillis() - nudgeStart).toFloat() / span).coerceIn(0f, 1f)
        if (t >= 1f) {
            nudgeStart = 0L
            return 0f
        }
        return sin(t * Math.PI).toFloat() * height * 0.03f
    }

    private fun atlasPoseFor(action: CharacterActionPolicy.Action): Pose? = when (action) {
        CharacterActionPolicy.Action.TYPING, CharacterActionPolicy.Action.CLIPBOARD -> Pose.Typing
        CharacterActionPolicy.Action.WRITING, CharacterActionPolicy.Action.READING -> Pose.Writing
        CharacterActionPolicy.Action.LISTENING -> Pose.Headphones
        CharacterActionPolicy.Action.TRANSLATING -> Pose.Translation
        CharacterActionPolicy.Action.WELCOME, CharacterActionPolicy.Action.SUCCESS,
        CharacterActionPolicy.Action.CELEBRATION -> Pose.Waving
        CharacterActionPolicy.Action.THINKING, CharacterActionPolicy.Action.CONFUSED,
        CharacterActionPolicy.Action.FOCUSED -> Pose.Blink
        CharacterActionPolicy.Action.RESTING -> Pose.Sleeping
        else -> null
    }

    private val actionStop = Runnable {
        actionSheet = null
        actionPose = null
        temporaryPose = null
        invalidate()
        val again = if (loopAction) lastAction else null
        if (again != null) playAction(again) else if (!directFeedback) reconcileMotion()
    }

    /**
     * Preview playback: an action is only allowed once the view is attached, shown and focused,
     * and a preview should keep cycling instead of freezing on its last frame after one hold.
     */
    private var lastAction: CharacterActionPolicy.Action? = null
    private var loopAction = false
    private var pendingAction: CharacterActionPolicy.Action? = null
    // Attach, visibility, focus and preference changes already call reconcileMotion.
    // Park a hidden preview here rather than polling a detached view every 120 ms.
    private fun runPendingPlay() {
        val action = pendingAction ?: return
        if (!motionAllowed()) return
        pendingAction = null
        playAction(action)
    }

    fun playActionWhenReady(action: CharacterActionPolicy.Action, loop: Boolean = false) {
        loopAction = loop
        pendingAction = action
        runPendingPlay()
    }

    private var toolPhase: ToolPhase? = null
    private var meterFrame = -1
    private var meterEnabled = false
    private var heldArtwork = false

    // The voice panel already throttles these samples. No audio data or history is retained.
    fun showListeningLevel(level: Float) {
        if (toolPhase != ToolPhase.LISTENING || !meterEnabled || !level.isFinite()) return
        val frame = (level.coerceIn(0f, 1f) * 4f).toInt()
        if (frame == meterFrame) return
        meterFrame = frame
        invalidate()
    }

    /** A tool owns its local pose until its next state change. Repeated partials are cheap. */
    fun showPhase(next: ToolPhase?) {
        if (next == toolPhase && next != null) return
        // A new tool owns the mascot immediately; an old idle gesture must not cover its prop.
        removeCallbacks(feedbackStep)
        removeCallbacks(feedbackEnd)
        directFeedback = false
        feedbackSteps = emptyList()
        temporaryPose = null
        blendFrom = null
        // The pose setter pauses motion before reconciling it. Do not enqueue a
        // resume of the new action in addition to its explicit first dispatch.
        toolPhase = null
        meterFrame = -1
        stopPreview()
        pose = next?.stance ?: Pose.Standing
        toolPhase = next
        if (next != null && next != ToolPhase.IDLE) {
            eligible = false
            scheduled = false
            removeCallbacks(step)
        }
        next?.reaction?.let { playActionWhenReady(it) }
    }

    fun stopPreview() {
        tapRequest++
        meterEnabled = false
        heldArtwork = false
        tapAtMs = 0L
        loopAction = false
        pendingAction = null
        removeCallbacks(actionStop)
        actionSheet = null
        actionPose = null
        invalidate()
    }

    /** Plays one dispatched reaction. Only [SharedCharacterScenes] should call this. */
    fun playAction(action: CharacterActionPolicy.Action) {
        if (!motionAllowed()) return
        tapAtMs = 0L
        dispatchAction(action, ++tapRequest)
    }

    /**
     * Plays [action] when its artwork is cached. A tap ([request] != 0) that arrives while the
     * sheet is still decoding is queued: the view has already nudged, and the action plays by
     * itself once the decode lands instead of being dropped.
     */
    private fun dispatchAction(action: CharacterActionPolicy.Action, request: Int) {
        if (!motionAllowed()) return
        // Item 100: low-RAM devices keep only the feedback poses (success/warning) that carry
        // meaning; idle/welcome/celebration loops are decorative and are skipped there.
        if (!CharacterPerformanceTier.allowsAction(context, action)) return
        // Extended actions are opt-out: users who only want the quiet idle life keep the old feel.
        if (!prefs.getBoolean("mascot_actions", true)) return
        removeCallbacks(step); scheduled = false
        removeCallbacks(actionStop)
        val choice = selected()
        lastAction = action
        // Cache lookups only. Decoding a 1-2 MiB sheet here was the 1-3 s tap freeze.
        val pose = CharacterExtensionAssets.pose(context, choice, action)
        val sheet = CharacterExtensionAssets.animation(context, choice, action)
        if (pose == null && sheet == null) {
            if (CharacterExtensionAssets.characterName(context, choice) == null) {
                // Themes without an extension pack keep the matching base-atlas response.
                atlasPoseFor(action)?.let { applyPose(it) }
            } else {
                CharacterExtensionAssets.preload(context, choice, listOf(action)) {
                    if (!isAttachedToWindow || request != tapRequest) return@preload
                    val readyPose = CharacterExtensionAssets.pose(context, choice, action)
                    val readySheet = CharacterExtensionAssets.animation(context, choice, action)
                    if (readyPose == null && readySheet == null) {
                        // Missing pack/asset: report once instead of requeueing the decode forever.
                        Timber.d("mascot action %s artwork unavailable", action)
                    } else {
                        dispatchAction(action, request)
                    }
                }
                Timber.d("mascot action %s queued until its artwork is decoded", action)
            }
            return
        }
        actionPose = pose
        actionSheet = sheet
        heldArtwork = action == toolPhase?.reaction
        meterEnabled = action == CharacterActionPolicy.Action.LISTENING && toolPhase == ToolPhase.LISTENING
        actionStart = SystemClock.uptimeMillis()
        actionLoopMs = sheet?.frames?.sumOf { it.durationMs } ?: 0L
        if (request != 0 && request == tapRequest && tapAtMs > 0L) {
            val latency = (SystemClock.uptimeMillis() - tapAtMs).coerceAtLeast(0L)
            tapAtMs = 0L
            Timber.d("mascot tap→action first frame: %d ms", latency)
            MainThreadBudget.record("mascot.tap.action", latency * 1_000_000L)
        }
        blendFrom = null
        invalidate()
        val window = if (actionLoopMs > 0L) minOf(actionLoopMs * 2, action.holdMs) else action.holdMs
        postDelayed(actionStop, window)
    }

    private fun drawExtension(canvas: Canvas): Boolean {
        painter.ensureReference(selected())
        val sheet = actionSheet
        if (sheet != null && actionLoopMs > 0L) {
            val elapsed = (SystemClock.uptimeMillis() - actionStart) % actionLoopMs
            var at = 0L
            for (frame in sheet.frames) {
                at += frame.durationMs
                if (elapsed < at) {
                    painter.drawPaintedFrame(canvas, sheet.bitmap, frame.rect, heightNormalized = true)
                    postInvalidateDelayed((at - elapsed).coerceAtLeast(1L))
                    return true
                }
            }
            return true
        }
        val pose = actionPose ?: return false
        // Extension poses are trimmed to their painted pixels at decode time, so the frame rect is
        // already the painted box.
        painter.drawPaintedFrame(canvas, pose, Rect(0, 0, pose.width, pose.height), trimmed = true, heightNormalized = true)
        return true
    }

    /**
     * Explicit, short character response for theme-picker interactions. It never
     * creates a background animator and honors animation-off / power-save settings.
     */
    fun showSelectionFeedback(next: Pose = Pose.Waving, replaceCurrent: Boolean = false) {
        if (!motionAllowed() || directFeedback && !replaceCurrent) return
        removeCallbacks(step);scheduled=false
        removeCallbacks(feedbackEnd)
        temporaryPose = if (basePose() == Pose.Sleeping) Pose.Blink else next
        directFeedback=true
        invalidate()
        postDelayed(feedbackEnd, 650L)
    }
    private val feedbackStep: Runnable = object : Runnable {
        override fun run() {
            if (!directFeedback) return
            if (feedbackIndex >= feedbackSteps.size) {
                feedbackEnd.run()
                return
            }
            val step = feedbackSteps[feedbackIndex++]
            val resolved: Pose = runCatching { Pose.valueOf(step.pose) }.getOrDefault(Pose.Standing)
            applyPose(resolved)
            invalidate()
            postDelayed(this, step.holdMs)
        }
    }

    /** Success and failure are different gestures even though the atlas holds still frames only. */
    private fun playGesture(feedback: String) {
        if (!motionAllowed()) return
        removeCallbacks(step); scheduled = false
        removeCallbacks(feedbackEnd)
        removeCallbacks(feedbackStep)
        feedbackSteps = CharacterMotionPolicy.sequence(feedback, basePose() == Pose.Sleeping)
        feedbackIndex = 0
        directFeedback = true
        post(feedbackStep)
    }

    private var feedbackSteps: List<CharacterMotionPolicy.Step> = emptyList()
    private var feedbackIndex = 0
    private var interactionIndex = 0
    fun reactToTap() {
        if (!motionAllowed() || directFeedback) return
        val started = System.nanoTime()
        // Immediate acknowledgement: the 140 ms sink and haptic tick are scheduled in this frame,
        // so the tap never feels dead while the reaction sheet decodes.
        nudgeFeedback()
        val request = ++tapRequest
        tapAtMs = SystemClock.uptimeMillis()
        try {
            val action = when (prefs.getString("mascot_tap_action", "Random")) {
                "None" -> { tapAtMs = 0L; return }
                "Wave" -> CharacterActionPolicy.Action.WELCOME
                "Blink" -> CharacterActionPolicy.Action.FOCUSED
                "Think" -> CharacterActionPolicy.Action.THINKING
                "Encourage" -> CharacterActionPolicy.Action.SUCCESS
                "Random" -> CharacterActionPolicy.Action.entries[interactionIndex++ % CharacterActionPolicy.Action.entries.size]
                else -> CharacterActionPolicy.Action.WELCOME
            }
            // A tap is an explicit request from the user, so it plays even when extended actions are
            // off. Low-tier devices use the cheap atlas feedback instead of the big sheets.
            val quiet = !prefs.getBoolean("mascot_actions", true) ||
                !CharacterPerformanceTier.allowsAction(context, action)
            if (quiet) {
                val responses = if (basePose() == Pose.Sleeping) listOf(Pose.Blink)
                    else listOf(Pose.Waving, Pose.Blink, Pose.Typing, Pose.Writing, Pose.Translation, Pose.Headphones)
                showSelectionFeedback(responses[interactionIndex++ % responses.size])
                val latency = (SystemClock.uptimeMillis() - tapAtMs).coerceAtLeast(0L)
                tapAtMs = 0L
                MainThreadBudget.record("mascot.tap.feedback", latency * 1_000_000L)
            } else {
                dispatchAction(action, request)
            }
        } finally {
            // The whole tap handler must stay inside one frame; an over-budget hit shows up as a
            // visible hitch on the settings page.
            MainThreadBudget.record("mascot.action", System.nanoTime() - started)
        }
    }
    fun sceneDescription()=if(selected()==3)context.getString(R.string.i18n_theme_scene_original) else CharacterScenePreferences.name(context,currentScene)
    // The scene-to-pose mapping lives in CharacterSceneTable so a character pack can override a
    // row in its manifest instead of requiring another branch here.
    private fun basePose(): Pose {
        if(!lifeScenesEnabled)return pose
        val name=CharacterSceneTable.poseName(context,selected(),currentScene)
        return Pose.entries.firstOrNull { it.name==name } ?: Pose.Standing
    }
    private fun resolveScene() {
        if(!lifeScenesEnabled)return
        val time=Calendar.getInstance()
        val activity=if (useSharedScene) SharedCharacterScenes.activity else when(pose) {
            Pose.Writing->CharacterScenePolicy.Activity.HANDWRITING
            Pose.Headphones->CharacterScenePolicy.Activity.LISTENING
            Pose.Translation->CharacterScenePolicy.Activity.TRANSLATING
            Pose.Typing->CharacterScenePolicy.Activity.TYPING
            else->if(ThemeManager.inputSessionActive)CharacterScenePolicy.Activity.TYPING else CharacterScenePolicy.Activity.NONE
        }
        val next=CharacterScenePolicy.resolve(CharacterScenePreferences.mode(prefs),
            time.get(Calendar.HOUR_OF_DAY)*60+time.get(Calendar.MINUTE),activity,CharacterScenePreferences.schedule(prefs))
        if(next!=currentScene){
            removeCallbacks(step);scheduled=false;stepIndex=0
            if(!directFeedback)applyPose(null)
            currentScene=next
        }
        contentDescription=when {
            isClickable && isLongClickable -> context.getString(R.string.i18n_theme_content_desc_click_long,characterName(),sceneDescription())
            isClickable -> context.getString(R.string.i18n_theme_content_desc_click,characterName(),sceneDescription())
            else -> context.getString(R.string.i18n_theme_content_desc,characterName(),sceneDescription())
        }
        onSceneChanged?.invoke(sceneDescription())
    }
    private val step = object : Runnable {
        override fun run() {
            scheduled = false
            if (!eligible || !isAttachedToWindow || !isShown || windowVisibility != VISIBLE) {
                stopMotion(); return
            }
            applyPose(when (stepIndex) { 0 -> Pose.Blink; 2 -> Pose.Waving; else -> null })
            val delay = when (stepIndex) { 0 -> 170L; 1 -> 160L; 2 -> 650L; else -> 8000L }
            stepIndex = (stepIndex + 1) % 4
            invalidate()
            schedule(delay)
        }
    }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            cachedAnimatorState = null
            reconcileMotion()
        }
    }
    private val themeListener = ThemeManager.OnThemeChangeListener { reconcileMotion();reconcileClock() }
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in setOf("penguin_theme_enabled", "mascot_theme", "penguin_animation", "disable_animation", "mascot_actions", "mascot_tap_action") || key?.startsWith("character_")==true) {refresh();reconcileClock()}
    }
    private fun selected(): Int {
        family?.let { return it }
        val explicit = prefs.contains("normal_mode_theme") || prefs.contains("light_mode_theme") ||
            prefs.contains("dark_mode_theme") || prefs.contains("follow_system_dark_mode")
        return ThemeChoice.selected(prefs.getBoolean("penguin_theme_enabled", !explicit), prefs.getString("mascot_theme", "Penguin"))
    }
    /**
     * Split-screen, freeform windows and landscape phones leave too little vertical room for the
     * mascot; it is decoration, so it steps aside instead of squeezing the keyboard.
     */
    private fun windowTooShort(): Boolean {
        val config = resources.configuration
        return minOf(config.screenHeightDp, config.screenWidthDp) < 320
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        requestLayout()
        refresh()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val config = resources.configuration
        val density = resources.displayMetrics.density
        val capDp = when {
            config.smallestScreenWidthDp >= 600 -> 96f
            config.screenHeightDp < 480 -> 56f
            config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE -> 60f
            else -> 72f
        }
        val cap = (capDp * density).toInt()
        if (measuredWidth > cap || measuredHeight > cap) {
            setMeasuredDimension(minOf(measuredWidth, cap), minOf(measuredHeight, cap))
        }
    }

    private fun refresh() {
        stopMotion()
        val choice = selected()
        visibility = if ((hideWhenOriginal && choice == 3) || windowTooShort()) GONE else VISIBLE
        contentDescription = characterName()
        if (isAttachedToWindow) MascotAtlasCache.request(this, selected())
        reconcileMotion()
        invalidate()
    }
    private fun characterName() = context.getString(if (selected() == 1)
        R.string.i18n_theme_character_nankanhai else R.string.i18n_theme_character_original)
    private var cachedAnimatorState: Boolean? = null
    private fun systemAnimationsEnabled() = cachedAnimatorState ?: arrayOf(
        Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE,
        Settings.Global.WINDOW_ANIMATION_SCALE
    ).all { Settings.Global.getFloat(context.contentResolver, it, 1f) > 0f }
        .also { cachedAnimatorState = it }
    private fun reconcileMotion() {
        if (!hostActive || !isAttachedToWindow || !isShown || windowVisibility != VISIBLE ||
            requiresInputSession && !ThemeManager.inputSessionActive) {
            removeCallbacks(preloadTask)
            removeCallbacks(nudgeTick)
            nudgeStart = 0L
            nudgeLoggedAt = 0L
            stopMotion()
            return
        }
        resolveScene()
        val allowed=motionAllowed()
        if (allowed && pendingAction != null) runPendingPlay()
        eligible=allowed && animateScene && (toolPhase == null || toolPhase == ToolPhase.IDLE) && basePose()!=Pose.Sleeping &&
            CharacterPerformanceTier.allowsIdleLife(context)
        if(!allowed){stopMotion()} else if(!directFeedback) {
            if(eligible){if(!scheduled)schedule(5000L)}else{removeCallbacks(step);scheduled=false;applyPose(null)}
        }
        invalidate()
    }
    private fun motionAllowed()=MascotMotionPolicy.canAnimate(
            hostActive && isAttachedToWindow && isShown && (hasWindowFocus() || requiresInputSession && ThemeManager.inputSessionActive) && windowVisibility == VISIBLE,
            selected(), prefs.getBoolean("penguin_animation", true), !prefs.getBoolean("disable_animation", false),
            ThemeManager.powerSaveMode && PowerSavePrefs.disableAnimations(context), systemAnimationsEnabled(),
            !requiresInputSession || ThemeManager.inputSessionActive)
        // 115: an animation that starts under memory pressure can be the allocation that gets the
        // IME killed.
        && !MemoryPressurePolicy.isExtremeLowMemory(context)
    private fun reconcileClock() {
        removeCallbacks(clockTick)
        val watch=lifeScenesEnabled && CharacterScenePreferences.mode(prefs)==CharacterScenePolicy.Mode.AUTO && (pose==Pose.Standing || requiresInputSession) && hostActive && isAttachedToWindow && isShown && windowVisibility==VISIBLE && (hasWindowFocus() || requiresInputSession && ThemeManager.inputSessionActive) && selected() in 0..2 && (!requiresInputSession || ThemeManager.inputSessionActive)
        if(watch && !clockRegistered) {
            ContextCompat.registerReceiver(context,clockChanged,IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED);addAction(Intent.ACTION_TIMEZONE_CHANGED);addAction(Intent.ACTION_DATE_CHANGED)
            },ContextCompat.RECEIVER_NOT_EXPORTED)
            clockRegistered=true
        } else if(!watch && clockRegistered){context.unregisterReceiver(clockChanged);clockRegistered=false}
        if(watch && CharacterScenePreferences.mode(prefs)==CharacterScenePolicy.Mode.AUTO)
            postDelayed(clockTick,CharacterScenePolicy.nextMinuteDelay(System.currentTimeMillis()))
    }
    private fun schedule(delay: Long) {
        scheduled = true
        postDelayed(step, delay)
    }
    private fun stopMotion() {
        meterEnabled = false
        heldArtwork = false
        if (pendingAction == null) pendingAction = if (loopAction) lastAction else toolPhase?.resumeReaction
        removeCallbacks(actionStop)
        actionSheet = null
        actionPose = null
        removeCallbacks(feedbackEnd)
        removeCallbacks(feedbackStep)
        feedbackSteps = emptyList()
        removeCallbacks(step)
        scheduled = false; eligible = false; stepIndex = 0; temporaryPose = null;directFeedback=false
        blendFrom = null
        invalidate()
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        cachedAnimatorState = null
        if (useSharedScene) SharedCharacterScenes.add(sharedListener)
        prefs.registerOnSharedPreferenceChangeListener(preferenceListener)
        ThemeManager.addOnChangedListener(themeListener)
        arrayOf(Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE,
            Settings.Global.WINDOW_ANIMATION_SCALE).forEach {
            context.contentResolver.registerContentObserver(Settings.Global.getUriFor(it), false, observer)
        }
        refresh()
        reconcileClock()
        // Warm the reaction artwork off the main thread right after the page settles, so the first
        // tap only swaps frames. Starting well inside 200 ms keeps early taps covered too.
        removeCallbacks(preloadTask)
        postDelayed(preloadTask, 120L)
    }

    /**
     * Prepares the reaction artwork taps are most likely to ask for. Decoding happens on
     * [CharacterExtensionAssets]'s background executor; taps that land before it finishes are
     * queued by [dispatchAction] and replay automatically, so nothing is dropped.
     */
    private fun preloadCharacterArtwork() {
        // State-bound components request only the artwork for their actual phase.
        // Avoid evicting useful tool sheets by warming the unrelated random tap set.
        if (toolPhase != null || !motionAllowed()) return
        if (!isAttachedToWindow || !hostActive || !isShown || windowVisibility != VISIBLE || selected() !in 0..2) return
        if (!prefs.getBoolean("mascot_actions", true)) return
        // The low-RAM policy only lets success/warning reactions through, so warming anything else
        // would waste cache. Every other tier warms the full tap set.
        val actions = if (CharacterPerformanceTier.tier(context) == CharacterPerformanceTier.Tier.LOW) {
            listOf(CharacterActionPolicy.Action.SUCCESS, CharacterActionPolicy.Action.WARNING)
        } else {
            tapPreloadActions
        }
        CharacterExtensionAssets.preload(context, selected(), actions) {
            if (isAttachedToWindow) invalidate()
        }
    }
    override fun onDetachedFromWindow() {
        SharedCharacterScenes.remove(sharedListener)
        stopMotion()
        removeCallbacks(preloadTask)
        removeCallbacks(nudgeTick)
        tapRequest++
        meterEnabled = false
        heldArtwork = false
        tapAtMs = 0L
        nudgeStart = 0L
        nudgeLoggedAt = 0L
        removeCallbacks(clockTick)
        if(clockRegistered){context.unregisterReceiver(clockChanged);clockRegistered=false}
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        ThemeManager.removeOnChangedListener(themeListener)
        context.contentResolver.unregisterContentObserver(observer)
        MascotAtlasCache.detach(this)
        super.onDetachedFromWindow()
    }
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow) {reconcileMotion();reconcileClock()}
    }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (isAttachedToWindow) {reconcileMotion();reconcileClock()}
    }
    override fun onWindowFocusChanged(hasWindowFocus:Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if(isAttachedToWindow){reconcileMotion();reconcileClock()}
    }
    private fun requestSceneFrame() {
        if (!hostActive || !isShown || windowVisibility != VISIBLE) return
        if (requiresInputSession && !ThemeManager.inputSessionActive) return
        if (ScenePower.constrained(context)) {
            postInvalidateDelayed(SceneFramePolicy.CONSTRAINED_INTERVAL_MS)
        } else {
            postInvalidateOnAnimation()
        }
    }

    internal fun atlasReady(started: Long) {
        if (started != MascotAtlasCache.generation) requestedGeneration = started
        invalidate()
    }

    private var requestedGeneration = MascotAtlasCache.generation
    private val paletteIcon by lazy(LazyThreadSafetyMode.NONE) {
        ContextCompat.getDrawable(context, R.drawable.ic_baseline_palette_24)?.mutate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val choice = selected()
        if (choice == 3) {
            val icon = paletteIcon ?: return
            icon.setTint(com.google.android.material.color.MaterialColors.getColor(context,
                com.google.android.material.R.attr.colorOnSurfaceVariant, ContextCompat.getColor(context, R.color.settings_secondary)))
            val size = (minOf(width, height)*.6f).toInt()
            icon.setBounds((width-size)/2, (height-size)/2, (width+size)/2, (height+size)/2)
            icon.draw(canvas); return
        }
        if (requestedGeneration != MascotAtlasCache.generation && isAttachedToWindow) {
            requestedGeneration = MascotAtlasCache.generation
            MascotAtlasCache.request(this, selected())
        }
        painter.ensureReference(choice)
        if (meterEnabled && meterFrame >= 0) {
            val levels = CharacterExtensionAssets.animation(context, choice, CharacterActionPolicy.Action.LISTENING)
            if (levels != null) {
                // The outer arc is brightest near frame zero.
                painter.drawPaintedFrame(canvas, levels.bitmap, levels.frames[4 - meterFrame].rect, heightNormalized = true)
                return
            }
        }
        if (drawExtension(canvas)) {
            // A single pose needs no frame loop. Sheets advance at their authored cadence.
            return
        }
        val heldTool = if (heldArtwork) toolPhase else null
        if (heldTool == ToolPhase.CALCULATING || heldTool == ToolPhase.READING) {
            // Keep the correct prop after a short reaction, without running a permanent loop.
            val sheet = heldTool.reaction?.let { CharacterExtensionAssets.animation(context, choice, it) }
            if (sheet != null) {
                painter.drawPaintedFrame(canvas, sheet.bitmap, sheet.frames.first().rect, heightNormalized = true)
                return
            }
        }
        val art = MascotAtlasCache[choice] ?: return
        val current = temporaryPose ?: basePose()
        // Gestures hold one still per pose, so breathing keeps a long hold from freezing.
        val gesturePlaying = feedbackSteps.isNotEmpty()
        val breath = if (gesturePlaying) {
            CharacterMotionPolicy.breathScale(SystemClock.uptimeMillis())
        } else 1f
        val from = blendFrom
        val elapsed = SystemClock.uptimeMillis() - blendAt
        if (from != null && from != current && elapsed < blendMs) {
            val t = MascotMotionPolicy.blend(elapsed.toFloat() / blendMs)
            drawPose(canvas, art, from, ((1f - t) * 255).toInt(), choice, breath)
            drawPose(canvas, art, current, (t * 255).toInt(), choice, breath)
            requestSceneFrame()
            return
        }
        blendFrom = null
        drawPose(canvas, art, current, 255, choice, breath)
        if (gesturePlaying) requestSceneFrame()
    }
    private fun drawPose(
        canvas: Canvas, art: MascotAtlasCache.Atlas, pose: Pose, alpha: Int, choice: Int, breath: Float = 1f
    ) {
        // Every atlas frame goes through the same painted-bounds fit as extension artwork, so a
        // pose change (or a tap) can never resize the character.
        painter.drawPaintedFrame(canvas, art.bitmap, art.frames.getValue(pose), alpha, breath, filter = choice != 0)
    }
}
