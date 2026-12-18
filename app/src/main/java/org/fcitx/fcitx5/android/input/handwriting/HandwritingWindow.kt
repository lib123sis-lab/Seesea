// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin

import org.fcitx.fcitx5.android.data.theme.ToolPhase

import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R

import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.data.theme.*
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*
import com.google.android.material.button.MaterialButton
import androidx.core.content.ContextCompat
import com.google.android.flexbox.FlexboxLayout
import com.google.android.flexbox.FlexWrap
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy
import org.fcitx.fcitx5.android.core.runtime.ModelResidency
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingFusion
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingDownloadRecovery
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingModelStore
import org.fcitx.fcitx5.android.input.handwriting.offline.NeuralModel
import org.fcitx.fcitx5.android.input.handwriting.offline.ZinniaModel
import org.fcitx.fcitx5.android.input.handwriting.offline.RecognitionWorker
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingDraft
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.ui.common.materialThemedContext
import org.fcitx.fcitx5.android.input.modes.InputModeController
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.candidates.CandidateTypography
import org.fcitx.fcitx5.android.ui.common.candidateSurfaceDrawable
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.utils.localizedResources
import org.mechdancer.dependency.manager.must
import timber.log.Timber

/** Default canvas uses the keyboard container; an explicit action opens a larger IME dialog. */
class HandwritingWindow : InputWindow.ExtendedInputWindow<HandwritingWindow>(), InputBroadcastReceiver {
    private val service by manager.inputMethodService()
    private val theme by manager.theme()
    private val windows: InputWindowManager by manager.must()
    private val modes: InputModeController by manager.must()
    private val materialContext by lazy { materialThemedContext(context, theme) }
    /** Strings follow the app language; views/dialogs keep [context] and [materialContext]. */
    private val strings by lazy { context.localizedResources() }
    override val title: String by lazy { strings.getString(R.string.i18n_input_hw_title) }
    override val showTitle = false
    override val useTransitions = false
    private var active = false
    private var characterOwner = 0L
    private var companionArt: org.fcitx.fcitx5.android.data.theme.MascotArtworkView? = null
    private var toolRevision=0L
    private val toolHandler=Handler(Looper.getMainLooper())
    private val toolListener=android.content.SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        if(key==InputToolPreferences.Tool.HANDWRITING.key && !toolEnabled()) toolHandler.post {
            if(active) { invalidateResults();OfflineRecognition.releaseNow();modes.returnToMode() }
        }
    }
    private fun toolEnabled()=InputToolPreferences.enabled(context,InputToolPreferences.Tool.HANDWRITING)
    private fun toolCurrent()=toolEnabled() && toolRevision==InputToolPreferences.revision(context,InputToolPreferences.Tool.HANDWRITING)
    private var generation = 0L
    /** Handwriting is Chinese-only: the English toggle was removed on purpose. */
    private val chinese = true
    private lateinit var pad: InkPad
    private lateinit var candidateRow: LinearLayout
    private lateinit var candidateScroll: HorizontalScrollView
    private lateinit var expandedRow: FlexboxLayout
    private lateinit var expandedScroll: ScrollView
    private var expanded = false
    /** §11 M-29：四角图标的两态；半屏=底排可见，全屏=收起底排让画板向上/向下扩展。 */
    private val bottomHeight get() = dp(54)
    private var fullscreen = false
    private lateinit var fullscreenButton: MaterialButton
    private lateinit var bottomBar: LinearLayout
    private var recognitionNeeded = false
    private var candidateFactories: List<() -> Button> = emptyList()
    private val draft = HandwritingDraft()
    private var firstSegment: String? = null
    private var recognitionToken = 0L
    private var recognitionConnection: android.view.inputmethod.InputConnection? = null
    private var recognitionSession = -1L
    private var phaseButtons = mutableListOf<Button>()
    private val autoRecognize = Runnable { if (active && pad.hasInk()) recognize() }
    /** Overlay writing keeps collecting ink; recognition starts only after a detected boundary. */
    private val overlayRecognize = Runnable {
        if (active && toolCurrent() && pad.hasInk() && HandwritingPreferences.overlayWriting(context)) {
            overlayRecognizeIdle()
        }
    }
    private fun dp(n: Int) = (n * context.resources.displayMetrics.density).toInt()
    private fun button(label: CharSequence, description: String, action: () -> Unit) = MaterialButton(materialContext).apply {
        text = label; contentDescription = description; isAllCaps = false
        minWidth = 0; minimumWidth = 0; minHeight = dp(48); minimumHeight = dp(48)
        setPadding(dp(6), 0, dp(6), 0)
        theme.bind(this) { view, palette ->
            view.backgroundTintList = ColorStateList.valueOf(palette.altKeyBackgroundColor)
            view.setTextColor(palette.altKeyTextColor)
            view.rippleColor = ColorStateList.valueOf(palette.keyPressHighlightColor)
        }
        isHapticFeedbackEnabled = false
        gravity = android.view.Gravity.CENTER
        isSingleLine = false
        maxLines = 2
        setOnClickListener { org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(this); action() }
    }
    /** Handwriting candidates share the ordinary candidate strip: bare text, no filled chip. */
    private fun candidateButton(label: CharSequence, description: String, action: () -> Unit) = MaterialButton(materialContext).apply {
        text = label; contentDescription = description; isAllCaps = false
        minWidth = 0; minimumWidth = 0; minHeight = dp(48); minimumHeight = dp(48)
        setPadding(dp(12), 0, dp(12), 0)
        includeFontPadding = false
        translationY = -dp(8).toFloat()
        insetTop = 0; insetBottom = 0
        isSingleLine = false; maxLines = 2
        setLineSpacing(0f, 1f)
        gravity = android.view.Gravity.CENTER
        org.fcitx.fcitx5.android.input.keyboard.KeyboardTypeface.apply(this)
        theme.bind(this) { view, palette ->
            view.background = candidateSurfaceDrawable(palette, false)
            view.setTextColor(palette.candidateTextColor)
            view.rippleColor = ColorStateList.valueOf(palette.keyPressHighlightColor)
        }
        isHapticFeedbackEnabled = false
        setOnClickListener { org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(this); action() }
    }
    /** Handwritten candidates carry their pinyin above the characters so homophones can be told apart; polyphones list every common reading. */
    private fun candidateLabel(text: String): CharSequence {
        val reading = HandwritingPinyin.annotate(text) ?: return text
        return SpannableStringBuilder(reading).append('\n').append(text)
            .apply { setSpan(RelativeSizeSpan(0.55f), 0, reading.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }
    private fun control(label: String, description: String, action: () -> Unit) =
        button(label, description, action).also { HandwritingControlStyle.apply(it, theme) }
    private fun setExpanded(value: Boolean) {
        expanded = value
        if (value && expandedRow.childCount == 0) candidateFactories.forEach {
            expandedRow.addView(it(), FlexboxLayout.LayoutParams(-2, dp(48)))
        }
        pad.visibility = if (value) View.GONE else View.VISIBLE
        expandedScroll.visibility = if (value) View.VISIBLE else View.GONE
    }
    /** §11 M-29 / 方案 B：同一窗口内两态切换几何 —— 全屏收起底排，把底排的 54dp 让给画板；
     *  两态四角图标贴在画板右上角同一位置，只换矢量与无障碍描述（外向角 ↔ 内收角）。
     *  InputWindow 没有动态高度 API，无法真的把 IME 窗口向上撑高，按 §11 允许的降级保留可操作画板。
     */
    private fun toggleFullscreen() {
        if (!::bottomBar.isInitialized || !::fullscreenButton.isInitialized) return
        fullscreen = !fullscreen
        pad.bottomInsetPx = if (fullscreen) 0 else bottomHeight
        bottomBar.visibility = if (fullscreen) View.GONE else View.VISIBLE
        fullscreenButton.icon = androidx.core.content.ContextCompat.getDrawable(
            materialContext,
            if (fullscreen) R.drawable.ic_handwriting_restore else R.drawable.ic_handwriting_fullscreen
        )
        fullscreenButton.contentDescription = strings.getString(
            if (fullscreen) R.string.i18n_input_hw_restore_desc else R.string.i18n_input_hw_fullscreen_desc
        )
        Timber.d("handwriting fullscreen=%b", fullscreen)
    }

    private fun invalidateResults() {
        SharedCharacterScenes.toolActivity(characterOwner, CharacterScenePolicy.Activity.NONE)
        recognitionNeeded = false
        generation++
        OfflineRecognition.cancel()
        if (::pad.isInitialized) {
            pad.removeCallbacks(autoRecognize)
            pad.removeCallbacks(overlayRecognize)
        }
        if (::candidateRow.isInitialized) candidateRow.removeAllViews()
        if (::expandedRow.isInitialized) expandedRow.removeAllViews()
        candidateFactories = emptyList()
        firstSegment = null
        if (::pad.isInitialized && ::expandedRow.isInitialized) setExpanded(false)
    }
    private fun message(text: String) {
        if (!::candidateRow.isInitialized) return
        candidateRow.removeAllViews()
        candidateRow.addView(TextView(context).apply {
            themeText(theme) { it.altKeyTextColor }
            this.text = text; textSize = 12f; gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }, LinearLayout.LayoutParams(-2, -1))
    }

    /**
     * 手写模型未下载时的入口提示：说明需要下载，并直接给一个「下载」按钮跳到设置页。
     * 旧行为是等用户写完一笔、识别失败后才出现一句笼统的「识别失败」。
     */
    private fun showDownloadPrompt() {
        if (!::candidateRow.isInitialized) return
        candidateRow.removeAllViews()
        candidateRow.addView(TextView(context).apply {
            themeText(theme) { it.altKeyTextColor }
            text = strings.getString(R.string.i18n_models_hw_missing)
            textSize = 12f; gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }, LinearLayout.LayoutParams(-2, -1))
        candidateRow.addView(button(
            strings.getString(R.string.i18n_models_hw_download_confirm),
            strings.getString(R.string.i18n_models_hw_download_confirm)
        ) { openModelSettings() }, LinearLayout.LayoutParams(-2, dp(48)))
    }

    /** 跳到「设置 → 手写模型」，下载完成回到面板即可直接识别。 */
    private fun openModelSettings() {
        runCatching {
            context.startActivity(android.content.Intent(
                context,
                org.fcitx.fcitx5.android.ui.main.MainActivity::class.java
            ).apply {
                action = android.content.Intent.ACTION_RUN
                putExtra(
                    org.fcitx.fcitx5.android.ui.main.MainActivity.EXTRA_SETTINGS_ROUTE,
                    org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute.HandwritingModels
                )
                addFlags(
                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                        android.content.Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            })
        }.onFailure {
            HandwritingDownloadRecovery.recordFailure(context, it.message ?: it.javaClass.simpleName)
            message(strings.getString(R.string.i18n_models_hw_missing))
        }
    }
    private fun createPad(): InkPad {
        lateinit var view: InkPad
        view = InkPad(context) {
            // A dismissed large canvas must not invalidate the restored main canvas.
            if (::pad.isInitialized && pad === view) {
                invalidateResults()
                if (active && toolCurrent() && pad.hasInk()) {
                    companionArt?.showPhase(ToolPhase.WRITING)
                    SharedCharacterScenes.toolActivity(characterOwner, CharacterScenePolicy.Activity.HANDWRITING)
                    pad.removeCallbacks(autoRecognize)
                    pad.removeCallbacks(overlayRecognize)
                    if (HandwritingPreferences.overlayWriting(context)) {
                        // Any new stroke keeps pushing the recognition timer back, so writing the
                        // next character never interrupts the stroke in progress. The character
                        // boundary check runs once the pen has been still for PAUSE_MS.
                        pad.postDelayed(overlayRecognize, OverlaySegmentation.PAUSE_MS)
                    } else {
                        pad.postDelayed(autoRecognize, AdaptiveInputPolicy.handwritingPauseMs)
                    }
                } else {
                    companionArt?.showPhase(null)
                }
            }
        }
        theme.bind(view) { ink, palette -> ink.applyPalette(palette) }
        return view
    }
    override fun onCreateView(): View {
        fullscreen = false
        pad = createPad().apply { bottomInsetPx = bottomHeight }
        expandedRow = FlexboxLayout(context).apply { flexWrap = FlexWrap.WRAP; themeBackground(theme) { it.keyboardColor } }
        expandedScroll = ScrollView(context).apply { addView(expandedRow); visibility = View.GONE }
        bottomBar = LinearLayout(materialContext).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            contentDescription = strings.getString(R.string.i18n_input_hw_bottom_actions_desc)
            themeBackground(theme) { it.keyboardColor }
            addView(control("", strings.getString(R.string.i18n_input_hw_language_switch_desc)) { modes.nextShort() }
                .apply { icon = androidx.core.content.ContextCompat.getDrawable(materialContext, R.drawable.ic_baseline_language_24); iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START; iconPadding = 0; setOnLongClickListener { org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(this, longPress = true); modes.nextLong(); true } }, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(control("⌫", strings.getString(R.string.i18n_input_hw_x_desc)) {
                if (pad.hasInk()) pad.undo() else service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }.apply {
                setOnLongClickListener {
                    org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(this, longPress = true)
                    draft.clear()
                    pad.clear()
                    draftMessage()
                    true
                }
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(FrameLayout(context).apply {
                // The ink pad keeps its rounded corners; paint the surrounding area with the pad colour
                // itself so the candidate-bar tint no longer shows through those corners.
                themeBackground(theme) { it.keyBackgroundColor }
                addView(pad, FrameLayout.LayoutParams(-1, -1))
                addView(expandedScroll, FrameLayout.LayoutParams(-1, -1))
                // §11 M-29：四角图标贴在画板右上角，两态同一位；半屏=外向角，全屏=内收角。
                fullscreenButton = control("", strings.getString(R.string.i18n_input_hw_fullscreen_desc)) { toggleFullscreen() }.apply {
                    icon = androidx.core.content.ContextCompat.getDrawable(materialContext, R.drawable.ic_handwriting_fullscreen)
                    iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                    iconPadding = 0
                    minWidth = dp(44); minimumWidth = dp(44)
                    translationY = 0f
                }
                addView(fullscreenButton, FrameLayout.LayoutParams(-2, dp(44)).apply {
                    gravity = android.view.Gravity.TOP or android.view.Gravity.END
                    marginEnd = dp(6); topMargin = dp(6)
                })
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(bottomBar, LinearLayout.LayoutParams(-1, bottomHeight))
        }
    }
    override fun onCreateBarExtension(): View {
        candidateRow = LinearLayout(context)
        candidateScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            contentDescription = strings.getString(R.string.i18n_input_hw_candidates_desc); addView(candidateRow)
        }
        return LinearLayout(context).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(org.fcitx.fcitx5.android.data.theme.MascotArtworkView(context).apply {
                pose = org.fcitx.fcitx5.android.data.theme.MascotArtworkView.Pose.Writing
                companionArt = this
                requiresInputSession = true
                hideWhenOriginal = true
            }, LinearLayout.LayoutParams(dp(32), dp(40)))
            addView(candidateScroll, LinearLayout.LayoutParams(0, -1, 1f))
        }.also { message(strings.getString(R.string.i18n_input_hw_empty_hint)) }
    }

    private fun draftMessage() {
        message(if (draft.text().isEmpty()) strings.getString(R.string.i18n_input_hw_empty_hint) else strings.getString(R.string.i18n_input_hw_draft_prefix, draft.text().takeLast(16)))
    }
    private fun stage(segment: String) {
        try { draft.stage(segment); pad.clear(); draftMessage() }
        catch (_: IllegalArgumentException) { message(strings.getString(R.string.i18n_input_hw_draft_too_long)) }
    }
    /**
     * Timer entry for overlay writing. The pen-up pause boundary has necessarily elapsed when this
     * runs; the spatial boundary is evaluated on the accumulated ink so a character written far
     * away from the previous one is treated as a new group instead of continuing the old glyph.
     */
    private fun overlayRecognizeIdle() {
        if (!active || !toolCurrent() || !pad.hasInk()) return
        val groups = overlaySegments()
        if (groups.isEmpty()) return
        Timber.d("Overlay writing: %d stroke(s) in %d group(s)", pad.overlayStrokes().size, groups.size)
        recognize()
    }

    private fun overlaySegments(): List<OverlaySegmentation.Group> =
        OverlaySegmentation.segment(
            pad.overlayStrokes(),
            OverlaySegmentation.characterWidth(pad.width / context.resources.displayMetrics.density, pad.pageHeightPx / context.resources.displayMetrics.density),
        )


    /** H4: clean the pad snapshot only for recognition; diagnostics keep the raw trace. */
    private fun preprocessSnapshot(strokes: List<Array<FloatArray>>): List<Array<FloatArray>> {
        if (!HandwritingPreferences.preprocessEnabled(context)) return strokes
        val cleaned = HandwritingPreprocess.preprocess(strokes.map { it.toList() })
        return cleaned.map { it.toTypedArray() }
    }

    private fun recognize(manual: Boolean = false) {
        if (!active || !toolCurrent() || isPassword(service.currentInputEditorInfo) || !pad.hasInk()) return
        invalidateResults()
        val token = generation
        val connection = service.currentInputConnection ?: return
        val session = service.inputSessionId
        val rawSnapshot = pad.snapshot()
        val snapshot = preprocessSnapshot(rawSnapshot)
        val language = chinese
        val started = SystemClock.elapsedRealtime()
        fun current() = active && toolCurrent() && token == generation && language == chinese &&
            connection === service.currentInputConnection && session == service.inputSessionId && !isPassword(service.currentInputEditorInfo)
        val isCurrent: () -> Boolean = { current() }
        SharedCharacterScenes.toolActivity(characterOwner, CharacterScenePolicy.Activity.HANDWRITING)
        message(strings.getString(R.string.i18n_input_hw_recognizing))
        recognitionToken = token
        recognitionConnection = connection
        recognitionSession = session
        phaseButtons = mutableListOf()
        val weights = fusionWeights()
        val previous = draft.text().takeLast(1)
        val groups = if (manual) emptyList() else overlayGroupSnapshots(rawSnapshot)
        if (groups.size >= 2) {
            recognizeGroups(groups, snapshot, weights, previous, started, isCurrent)
        } else {
            recognizeWhole(snapshot, manual, weights, previous, started, isCurrent)
        }
    }

    /** Single-pass recognition over the whole pad; the H4 cleanup already happened upstream. */
    private fun recognizeWhole(
        snapshot: List<Array<FloatArray>>,
        manual: Boolean,
        weights: Pair<Float, Float>,
        previous: String,
        started: Long,
        isCurrent: () -> Boolean,
    ) {
        OfflineRecognition.submitFused(snapshot, chinese, { track ->
            if (isCurrent()) {
                val fused = rerankFused(
                    HandwritingFusion.fuse(HandwritingFusion.track(track), emptyList(), weights.first, weights.second),
                    previous,
                )
                if (fused.isNotEmpty()) {
                    renderFast(fused)
                    Timber.d("Handwriting fast timing track=%d firstScreen=%d", track.size, SystemClock.elapsedRealtime() - started)
                }
            }
        }, { result ->
            if (isCurrent()) {
                SharedCharacterScenes.toolActivity(characterOwner, CharacterScenePolicy.Activity.NONE)
                val image = result.image
                val uncertain = manual && image != null && image.candidates.isEmpty() && image.uncertainCandidates.isNotEmpty()
                val imageCandidates = when {
                    image == null -> emptyList()
                    image.candidates.isNotEmpty() -> image.candidates
                    uncertain -> image.uncertainCandidates
                    else -> emptyList()
                }
                val fused = rerankFused(
                    HandwritingFusion.fuse(
                        HandwritingFusion.track(result.track),
                        HandwritingFusion.image(imageCandidates),
                        weights.first, weights.second,
                    ),
                    previous,
                )
                if (fused.isEmpty() && phaseButtons.isEmpty()) {
                    message(if (manual) strings.getString(R.string.i18n_input_hw_not_confirmed_rewrite) else strings.getString(R.string.i18n_input_hw_not_confirmed_continue))
                    recognitionNeeded = true
                    if (!manual && image != null && image.uncertainCandidates.isNotEmpty()) candidateRow.addView(
                        button(strings.getString(R.string.i18n_input_hw_verify_candidates), strings.getString(R.string.i18n_input_hw_verify_candidates_desc)) {
                            if (isCurrent()) recognize(true)
                        }, LinearLayout.LayoutParams(-2, -1),
                    )
                } else {
                    if (uncertain) message(strings.getString(R.string.i18n_input_hw_verify_needed))
                    renderFinal(fused, uncertain)
                    if (image != null) {
                        AdaptiveInputPolicy.recordRecognitionCost(image.processingMillis())
                    }
                    val total = SystemClock.elapsedRealtime() - started
                    Timber.d(
                        "Handwriting fused timing track=%d image=%d fused=%d top1=%.3f shapeLike=%s escalate=%s total=%d",
                        result.track.size, imageCandidates.size, fused.size, fused.firstOrNull()?.share ?: 0f,
                        result.shapeLike, HandwritingFusion.shouldEscalate(fused, result.shapeLike), total,
                    )
                }
            }
        }, { error ->
            if (isCurrent()) {
                SharedCharacterScenes.toolActivity(characterOwner, CharacterScenePolicy.Activity.NONE)
                if (phaseButtons.isEmpty()) {
                    companionArt?.showPhase(ToolPhase.ERROR)
                    recognitionNeeded = true
                    if (HandwritingDownloadRecovery.shouldOfferDownload(
                            HandwritingModelStore.ready(context), error
                        )
                    ) {
                        // 模型缺失是可操作失败：记录原因并直接给下载入口，而不是笼统的「识别失败」。
                        HandwritingDownloadRecovery.recordFailure(
                            context,
                            error.message ?: error.javaClass.simpleName
                        )
                        showDownloadPrompt()
                    } else {
                        message(if (error is IllegalArgumentException) strings.getString(R.string.i18n_input_hw_stroke_too_small) else strings.getString(R.string.i18n_input_hw_recognize_failed))
                    }
                    Timber.w(error, "Offline handwriting failed")
                } else {
                    Timber.w(error, "Raster handwriting failed; keeping %d stroke candidates", phaseButtons.size)
                }
            }
        })
    }

    /**
     * 叠写: recognises every [OverlaySegmentation] group on its own and lets
     * [HandwritingOverlayAssembly] join the per-group candidates into phrase candidates. Any group
     * that yields nothing (or fails) degrades to the whole-pad pass, so no ink is ever dropped.
     */
    private fun recognizeGroups(
        groups: List<List<Array<FloatArray>>>,
        wholeInk: List<Array<FloatArray>>,
        weights: Pair<Float, Float>,
        previous: String,
        started: Long,
        isCurrent: () -> Boolean,
    ) {
        val collected = ArrayList<List<HandwritingOverlayAssembly.Item>>(groups.size)
        var fellBack = false
        fun fallBack(reason: String) {
            if (fellBack || !isCurrent()) return
            fellBack = true
            Timber.d("Overlay recognition fell back to the whole pad: %s", reason)
            recognizeWhole(wholeInk, false, weights, previous, started, isCurrent)
        }
        fun step(index: Int) {
            if (!isCurrent() || fellBack) return
            if (index == groups.size) {
                finishGroups(collected, previous, started, isCurrent)
                return
            }
            val group = preprocessSnapshot(groups[index])
            OfflineRecognition.submitFused(group, chinese, {}, { result ->
                if (!isCurrent() || fellBack) return@submitFused
                val image = result.image
                val candidates = when {
                    image == null -> emptyList()
                    image.candidates.isNotEmpty() -> image.candidates
                    else -> image.uncertainCandidates
                }
                if (candidates.isEmpty()) {
                    fallBack("group ${index + 1} had no candidate")
                } else {
                    collected += candidates.map {
                        HandwritingOverlayAssembly.Item(
                            it.text,
                            it.ctcProbability?.coerceIn(0.0, 1.0) ?: sigmoid(it.score),
                        )
                    }
                    step(index + 1)
                }
            }, { error ->
                if (isCurrent()) {
                    Timber.w(error, "Overlay group %d failed", index + 1)
                    fallBack("group ${index + 1} failed")
                }
            })
        }
        step(0)
    }

    /** Renders the assembled 叠写 phrase candidates through the usual H2 rerank and layout. */
    private fun finishGroups(
        groups: List<List<HandwritingOverlayAssembly.Item>>,
        previous: String,
        started: Long,
        isCurrent: () -> Boolean,
    ) {
        if (!isCurrent()) return
        SharedCharacterScenes.toolActivity(characterOwner, CharacterScenePolicy.Activity.NONE)
        val assembled = HandwritingOverlayAssembly.assemble(groups)
        if (assembled.isEmpty()) {
            recognitionNeeded = true
            message(strings.getString(R.string.i18n_input_hw_not_confirmed_continue))
            return
        }
        val fused = rerankFused(
            assembled.map { HandwritingFusion.Fused(it.text, 0f, 0f, it.confidence.toFloat(), it.confidence.toFloat()) },
            previous,
        )
        renderFinal(fused, false)
        Timber.d("Handwriting overlay timing groups=%d candidates=%d top1=%.3f total=%d",
            groups.size, fused.size, fused.firstOrNull()?.share ?: 0f, SystemClock.elapsedRealtime() - started)
    }

    private fun sigmoid(score: Double): Double = 1.0 / (1.0 + kotlin.math.exp(-score))

    /**
     * Splits the raw pad snapshot along [OverlaySegmentation] boundaries. Returns an empty list
     * (single-pass path) when overlay writing is off, when there is nothing to split, or when the
     * segmentation and the ink disagree about the stroke count.
     */
    private fun overlayGroupSnapshots(raw: List<Array<FloatArray>>): List<List<Array<FloatArray>>> {
        if (!HandwritingPreferences.overlayWriting(context)) return emptyList()
        val strokes = pad.overlayStrokes()
        if (strokes.size < 2 || strokes.size != raw.size) return emptyList()
        val groups = OverlaySegmentation.segment(
            strokes,
            OverlaySegmentation.characterWidth(
                pad.width / context.resources.displayMetrics.density,
                pad.pageHeightPx / context.resources.displayMetrics.density,
            ),
        )
        if (groups.size < 2 || groups.sumOf { it.strokes.size } != raw.size) return emptyList()
        var index = 0
        return groups.map { group ->
            val slice = raw.subList(index, index + group.strokes.size).map { it.copyOf() }
            index += group.strokes.size
            slice
        }
    }

    private fun recognizedCurrent() = active && toolCurrent() && recognitionToken == generation && chinese &&
        recognitionConnection === service.currentInputConnection && recognitionSession == service.inputSessionId &&
        !isPassword(service.currentInputEditorInfo)

    private fun fusionWeights(): Pair<Float, Float> {
        val defaults = HandwritingFusion.TRACK_WEIGHT to HandwritingFusion.IMAGE_WEIGHT
        if (!BuildConfig.DEBUG) return defaults
        val preferences = InputToolPreferences.preferences(context)
        val track = preferences.getFloat("handwriting-fusion-track-weight", defaults.first).coerceIn(0f, 1f)
        val image = preferences.getFloat("handwriting-fusion-image-weight", defaults.second).coerceIn(0f, 1f)
        return if (track + image > 0f) track to image else defaults
    }

    private fun rerankFused(fused: List<HandwritingFusion.Fused>, previous: String): List<HandwritingFusion.Fused> {
        if (fused.size < 2) return fused
        val items = fused.map { HandwritingRerankItem(it.text, it.fused.toDouble(), it.share.toDouble()) }
        val order = HandwritingRerank.rerank(
            items, previous, HandwritingBigram.scorer(), HandwritingPreferences.rerankWeights(context),
            HandwritingPreferences.rerankEnabled(context),
        ).map { it.text }
        val byText = fused.associateBy { it.text }
        return order.mapNotNull { byText[it] }.ifEmpty { fused }
    }

    private fun makeFusedCandidate(text: String, uncertain: Boolean) = candidateButton(
        candidateLabel(draft.text() + text),
        if (uncertain) strings.getString(R.string.i18n_input_hw_uncertain_candidate, text)
        else strings.getString(R.string.i18n_input_hw_tap_candidate, text),
    ) { if (recognizedCurrent()) commitCandidate(text) }.apply {
        CandidateTypography.apply(this)
        setOnLongClickListener { if (recognizedCurrent()) stage(text); true }
    }

    private fun commitCandidate(text: String) {
        try {
            service.commitText(draft.with(text)); draft.clear(); pad.clear()
            companionArt?.showPhase(ToolPhase.READY)
            // The committed text is frozen: a late raster pass must never rewrite it.
            generation++
            OfflineRecognition.cancel()
            message(strings.getString(R.string.i18n_input_hw_inserted_continue))
        } catch (_: IllegalArgumentException) {
            message(strings.getString(R.string.i18n_input_hw_text_too_long))
        }
    }

    private fun renderFast(fused: List<HandwritingFusion.Fused>) {
        candidateRow.removeAllViews()
        phaseButtons = mutableListOf()
        fused.forEach { candidate ->
            val created = makeFusedCandidate(candidate.text, uncertain = false)
            candidateRow.addView(created, LinearLayout.LayoutParams(-2, -1))
            phaseButtons.add(created)
        }
        candidateFactories = fused.map { candidate -> { makeFusedCandidate(candidate.text, uncertain = false) } }
        recognitionNeeded = false
        firstSegment = fused.firstOrNull()?.text
        candidateScroll.scrollTo(0, 0)
    }

    private fun renderFinal(fused: List<HandwritingFusion.Fused>, uncertain: Boolean) {
        // Preserve the hit target already under a finger. The fast pass remains usable
        // until the next stroke instead of changing what ACTION_UP would commit.
        if (phaseButtons.any { it.isPressed }) return
        val texts = fused.map { it.text }
        companionArt?.showPhase(if (uncertain || texts.isEmpty()) ToolPhase.REVIEW else ToolPhase.READING)
        if (texts.isEmpty()) return
        while (phaseButtons.size < texts.size) {
            val created = makeFusedCandidate(texts[phaseButtons.size], uncertain)
            candidateRow.addView(created, LinearLayout.LayoutParams(-2, -1))
            phaseButtons.add(created)
        }
        texts.forEachIndexed { index, text ->
            phaseButtons[index].apply {
                this.text = candidateLabel(draft.text() + text)
                contentDescription = if (uncertain) strings.getString(R.string.i18n_input_hw_uncertain_candidate, text)
                else strings.getString(R.string.i18n_input_hw_tap_candidate, text)
                setOnClickListener {
                    if (recognizedCurrent()) {
                        org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(this)
                        commitCandidate(text)
                    }
                }
                setOnLongClickListener { if (recognizedCurrent()) stage(text); true }
                visibility = View.VISIBLE
            }
        }
        for (index in texts.size until phaseButtons.size) phaseButtons[index].visibility = View.GONE
        candidateFactories = fused.map { candidate -> { makeFusedCandidate(candidate.text, uncertain) } }
        recognitionNeeded = false
        firstSegment = if (uncertain) null else texts.firstOrNull()
    }

    override fun onAttached() {
        companionArt?.showPhase(null)
        if(!toolEnabled()) { modes.returnToMode();return }
        toolRevision=InputToolPreferences.revision(context,InputToolPreferences.Tool.HANDWRITING)
        active = true
        modes.resumeInk(false)?.let { saved ->
            saved.segments.forEach(draft::stage)
            if (saved.segments.isNotEmpty()) draftMessage()
            pad.resume(saved)
        }
        characterOwner = SharedCharacterScenes.openTool()
        InputToolPreferences.preferences(context).registerOnSharedPreferenceChangeListener(toolListener)
        // 入口先查模型：未下载时直接给下载提示，而不是等用户写完一笔再报「识别失败」。
        if (HandwritingDownloadRecovery.needsDownload(HandwritingModelStore.ready(context))) {
            OfflineRecognition.releaseNow()
            showDownloadPrompt()
        } else {
            OfflineRecognition.activate(context.applicationContext)
            HandwritingBigram.prepare(context.applicationContext)
        }
    }
    override fun onDetached() {
        companionArt?.showPhase(null)
        active = false
        SharedCharacterScenes.close(characterOwner); characterOwner = 0L
        InputToolPreferences.preferences(context).unregisterOnSharedPreferenceChangeListener(toolListener)
        toolHandler.removeCallbacksAndMessages(null)
        invalidateResults(); draft.clear(); pad.clear()
        if(toolEnabled()) OfflineRecognition.releaseAfterPause() else OfflineRecognition.releaseNow()
    }

    internal fun pauseInk() = if (active && ::pad.isInitialized) pad.pause(draft.snapshot()) else null

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        SharedCharacterScenes.close(characterOwner); characterOwner = 0L
        if (active && !isPassword(info)) characterOwner = SharedCharacterScenes.openTool()
        draft.clear(); invalidateResults(); if (::pad.isInitialized) pad.clear()
        if (isPassword(info)) windows.attachWindow(KeyboardWindow)
    }
    companion object {
        /** Delegates to the application-level policy (124); kept for existing call sites. */
        fun isPassword(info: EditorInfo?): Boolean =
            org.fcitx.fcitx5.android.input.PasswordFieldPolicy.isPassword(info)
    }
}
