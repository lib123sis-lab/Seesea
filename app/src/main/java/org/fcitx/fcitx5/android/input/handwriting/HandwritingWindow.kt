// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting


import org.fcitx.fcitx5.android.data.theme.ToolPhase

import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R

import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.fcitx.fcitx5.android.data.theme.*
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import org.fcitx.fcitx5.android.input.handwriting.offline.NeuralModel
import org.fcitx.fcitx5.android.input.handwriting.offline.ZinniaModel
import org.fcitx.fcitx5.android.input.handwriting.offline.RecognitionWorker
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingDraft
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.ui.common.materialThemedContext
import org.fcitx.fcitx5.android.input.modes.InputModeController
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.ui.common.candidateSurfaceDrawable
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.utils.localizedResources
import org.mechdancer.dependency.manager.must
import timber.log.Timber
import org.fcitx.fcitx5.android.input.toolbar.LiftTools
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent

/** The candidates, writing area and controls share one surface in every theme. */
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
    override val hideOrdinaryBar = true
    override val additionalHeightPx get() = dp(48)
    override fun onCreateBarExtension(): View? = null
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
    private val bar: KawaiiBarComponent by manager.must()
    private lateinit var board: LinearLayout
    internal fun setSafeBottom(px: Int) {
        if (::board.isInitialized && board.paddingBottom != px) board.setPadding(0, 0, 0, px)
    }

    private val bottomHeight get() = dp(54)

    internal fun showSpeech(panel: View) {
        board.addView(panel, 0, LinearLayout.LayoutParams(-1, -2))
    }

    private fun centerKey(): MaterialButton {
        val key = control("", "") {}
        fun refresh() {
            val labels = LiftTools.labels(context)
            val id = LiftTools.inkShortcut(context, labels.keys)
            key.contentDescription = labels[id]
            key.icon = androidx.core.content.ContextCompat.getDrawable(materialContext, LiftTools.icon(id))
            key.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            key.iconPadding = 0
            key.setOnClickListener {
                org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(it)
                when (id) {
                    "voice" -> modes.voice()
                    "script" -> service.postFcitxJob {
                        statusArea().firstOrNull { it.icon.startsWith("fcitx-chttrans") }?.let { activateAction(it.id) }
                    }
                    else -> bar.runLiftTool(id)
                }
            }
        }
        refresh()
        key.setOnLongClickListener {
            LiftTools.configure(context, null, ::refresh) { service.showDialog(it) }
            true
        }
        return key
    }

    private var recognitionNeeded = false
    private var candidateFactories: List<() -> Button> = emptyList()
    private val draft = HandwritingDraft()
    private val choices = InkSessionChoices()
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
    private fun candidateButton(label: CharSequence, description: String, action: () -> Unit): MaterialButton =
        object : MaterialButton(materialContext) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                // A reused single-glyph slot can arrive with an exact, stale 48 dp spec.
                // The horizontal scroller accepts the measured content width.
                val spec = View.MeasureSpec.makeMeasureSpec(handwritingWidthPx(), View.MeasureSpec.EXACTLY)
                super.onMeasure(spec, heightMeasureSpec)
            }
        }.apply {
        text = label; contentDescription = description; isAllCaps = false
        minWidth = 0; minimumWidth = 0; minHeight = dp(48); minimumHeight = dp(48)
        setPadding(dp(12), 0, dp(12), 0)
        includeFontPadding = false
        insetTop = 0; insetBottom = 0
        isSingleLine = false; maxLines = 2
        setLineSpacing(0f, 1f)
        gravity = android.view.Gravity.CENTER
        org.fcitx.fcitx5.android.input.keyboard.KeyboardTypeface.apply(this)
        theme.bind(this) { view, palette ->
            view.background = candidateSurfaceDrawable(palette, false)
            // The strip now sits on the writing surface, not the separate candidate photo.
            view.setTextColor(palette.keyTextColor)
            view.rippleColor = ColorStateList.valueOf(palette.keyPressHighlightColor)
        }
        isHapticFeedbackEnabled = false
        setOnClickListener { org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(this); action() }
    }
    private fun control(label: String, description: String, action: () -> Unit) =
        button(label, description, action).also { HandwritingControlStyle.apply(it, theme) }
    private fun setExpanded(value: Boolean) {
        expanded = value
        if (value && expandedRow.childCount == 0) candidateFactories.forEach {
            val chip = it()
            expandedRow.addView(chip, FlexboxLayout.LayoutParams(chip.handwritingWidthPx(), dp(48)).apply {
                flexShrink = 0f
            })
        }
        pad.visibility = if (value) View.GONE else View.VISIBLE
        expandedScroll.visibility = if (value) View.VISIBLE else View.GONE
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
            themeText(theme) { it.keyTextColor }
            this.text = text; textSize = 12f; gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }, LinearLayout.LayoutParams(-2, -1))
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
                        // boundary check runs once the pen has been still for the recent writing cadence.
                        pad.postDelayed(overlayRecognize, pad.overlayPauseMs())
                    } else {
                        pad.postDelayed(autoRecognize, maxOf(AdaptiveInputPolicy.handwritingPauseMs, pad.overlayPauseMs()))
                    }
                } else {
                    companionArt?.showPhase(null)
                }
            }
        }
        theme.bind(view) { ink, palette -> ink.applyPalette(palette, sharedSurface = true) }
        return view
    }
    override fun onCreateView(): View {
        pad = createPad().apply { bottomInsetPx = bottomHeight }
        expandedRow = FlexboxLayout(context).apply { flexWrap = FlexWrap.WRAP
            setBackgroundColor(android.graphics.Color.TRANSPARENT) }
        expandedScroll = ScrollView(context).apply { addView(expandedRow); visibility = View.GONE }
        val bottomBar = LinearLayout(materialContext).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            contentDescription = strings.getString(R.string.i18n_input_hw_bottom_actions_desc)
            addView(control("", strings.getString(R.string.i18n_input_hw_language_switch_desc)) { modes.nextShort() }
                .apply { icon = androidx.core.content.ContextCompat.getDrawable(materialContext, R.drawable.ic_baseline_language_24); iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START; iconPadding = 0; setOnLongClickListener { org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(this, longPress = true); modes.picker(); true } }, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(centerKey(), LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(control("", strings.getString(R.string.i18n_input_hw_x_desc)) {
                if (pad.hasInk()) pad.undo() else service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }.apply {
                icon = androidx.core.content.ContextCompat.getDrawable(materialContext, R.drawable.ic_baseline_backspace_24)
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                iconPadding = 0
                val gesture = InkBackspace(this, { pad.hasInk() || draft.text().isNotEmpty() },
                    remove = { if (pad.hasInk()) pad.undo() else { draft.undo(); draftMessage() } },
                    clear = { draft.clear(); pad.clear(); draftMessage() },
                    done = {}, editorDelete = { service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) })
                setOnTouchListener { _, event -> gesture.touch(event) }
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            board = this
            addView(candidateStrip(), LinearLayout.LayoutParams(-1, dp(48)))
            // The outer container owns the theme backdrop. Only this layer tints the board.
            themeBackground(theme) { if (ThemeManager.glassActive)
                androidx.core.graphics.ColorUtils.setAlphaComponent(it.keyBackgroundColor, 108)
                else it.keyBackgroundColor }
            addView(FrameLayout(context).apply {
                addView(pad, FrameLayout.LayoutParams(-1, -1))
                addView(expandedScroll, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(bottomBar, LinearLayout.LayoutParams(-1, bottomHeight))
        }.let { surface ->
            FrameLayout(context).apply { addView(surface, FrameLayout.LayoutParams(-1, -1)) }
        }
    }
    private fun candidateStrip(): View {
        candidateRow = LinearLayout(context)
        candidateScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            contentDescription = strings.getString(R.string.i18n_input_hw_candidates_desc)
            addView(candidateRow, FrameLayout.LayoutParams(-2, -1))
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
        candidateScroll.scrollTo(0, 0)
        val weights = fusionWeights()
        val previous = draft.text().takeLast(1).ifEmpty {
            choices.context(session, service.directEditGeneration,
                chinese && PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo))
        }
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
                val tracks = HandwritingFusion.track(result.track)
                val images = HandwritingFusion.image(imageCandidates)
                val ranked = rerankFused(
                    HandwritingFusion.fuse(tracks, images, weights.first, weights.second),
                    previous,
                )
                val suspect = uncertain || image?.suspectTrace == true
                val refined = HandwritingFusion.refine(
                    ranked, imageCandidates, chinese && HandwritingFusion.connected(snapshot), suspect,
                )
                val fused = HandwritingFusion.corroborate(refined, tracks, images, result.additional, suspect)
                if (fused.isEmpty() && phaseButtons.isEmpty()) {
                    message(if (manual) strings.getString(R.string.i18n_input_hw_not_confirmed_rewrite) else strings.getString(R.string.i18n_input_hw_not_confirmed_continue))
                    recognitionNeeded = true
                    if (!manual && image != null && image.uncertainCandidates.isNotEmpty()) candidateRow.addView(
                        button(strings.getString(R.string.i18n_input_hw_verify_candidates), strings.getString(R.string.i18n_input_hw_verify_candidates_desc)) {
                            if (isCurrent()) recognize(true)
                        }, LinearLayout.LayoutParams(-2, -1),
                    )
                } else {
                    if (uncertain && phaseButtons.isEmpty())
                        message(strings.getString(R.string.i18n_input_hw_verify_needed))
                    val extra = result.additional.map { HandwritingFusion.Fused(it, 0f, 0f, 0f, 0f) }
                    val supplemented = HandwritingFusion.supplement(fused, extra) { it.text }
                    val extended = HandwritingFusion.withDirections(supplemented, result.directional, images)
                    renderFinal(HandwritingFusion.withCommon(extended, result.common), uncertain)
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
                    message(strings.getString(if (error is IllegalArgumentException)
                        R.string.i18n_input_hw_stroke_too_small else R.string.i18n_input_hw_recognize_failed))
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
                val glyphs = candidates.filter { it.text.codePointCount(0, it.text.length) == 1 }
                if (glyphs.isEmpty()) {
                    fallBack("group ${index + 1} had no candidate")
                } else {
                    collected += HandwritingOverlayAssembly.withCommon(result.common, glyphs.map {
                        HandwritingOverlayAssembly.Item(
                            it.text,
                            it.ctcProbability?.coerceIn(0.0, 1.0) ?: sigmoid(it.score),
                        )
                    })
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
        val assembled = HandwritingOverlayAssembly.assemble(groups,
            pairSupport = HandwritingRerank.pairSupport(HandwritingPreferences.rerankEnabled(context)))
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
        handwritingLabel(draft.text() + text),
        if (uncertain) strings.getString(R.string.i18n_input_hw_uncertain_candidate, text)
        else strings.getString(R.string.i18n_input_hw_tap_candidate, text),
    ) { if (recognizedCurrent()) commitCandidate(text) }.apply {
        fitHandwritingLabel()
        setOnLongClickListener { if (recognizedCurrent()) stage(text); true }
    }

    private fun commitCandidate(text: String) {
        try {
            val leader = firstSegment.takeIf { draft.text().isEmpty() }
            service.commitText(draft.with(text))
            choices.selected(service.inputSessionId, service.directEditGeneration,
                chinese && PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo), leader, text)
            draft.clear()
            pad.clear()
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
            candidateRow.addView(created, LinearLayout.LayoutParams(created.handwritingWidthPx(), -1))
            phaseButtons.add(created)
        }
        candidateFactories = fused.map { candidate -> { makeFusedCandidate(candidate.text, uncertain = false) } }
        recognitionNeeded = false
        firstSegment = fused.firstOrNull()?.text
        candidateScroll.scrollTo(0, 0)
    }

    private fun renderFinal(ranked: List<HandwritingFusion.Fused>, uncertain: Boolean) {
        // Preserve the hit target already under a finger. The fast pass remains usable
        // until the next stroke instead of changing what ACTION_UP would commit.
        if (phaseButtons.any { it.isPressed }) return
        val fused = if (uncertain) ranked else choices.order(service.inputSessionId,
            chinese && PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo), ranked) { it.text }
        val texts = fused.map { it.text }
        companionArt?.showPhase(if (uncertain || texts.isEmpty()) ToolPhase.REVIEW else ToolPhase.READING)
        if (texts.isEmpty()) return
        // Rebuild single-character slots when the second pass returns phrases.
        // Keep the fast buttons for the common case of a same-length rerank.
        if (texts.indices.any { index ->
                val old = phaseButtons.getOrNull(index)?.text?.toString()?.substringAfterLast('\n')
                old != null && old.length != draft.text().length + texts[index].length
            }) {
            candidateRow.removeAllViews()
            phaseButtons.clear()
        }
        if (phaseButtons.isEmpty() && !uncertain) candidateRow.removeAllViews()
        while (phaseButtons.size < texts.size) {
            val created = makeFusedCandidate(texts[phaseButtons.size], uncertain)
            candidateRow.addView(created, LinearLayout.LayoutParams(created.handwritingWidthPx(), -1))
            phaseButtons.add(created)
        }
        texts.forEachIndexed { index, text ->
            phaseButtons[index].apply {
                this.text = handwritingLabel(draft.text() + text)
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
        modes.resumeInk()?.let { saved ->
            saved.segments.forEach(draft::stage)
            if (saved.segments.isNotEmpty()) draftMessage()
            pad.resume(saved)
        }
        characterOwner = SharedCharacterScenes.openTool()
        InputToolPreferences.preferences(context).registerOnSharedPreferenceChangeListener(toolListener)
        OfflineRecognition.activate(context.applicationContext)
        HandwritingBigram.prepare(context.applicationContext)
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
        windows.closeInkVoice()
        draft.clear(); invalidateResults(); if (::pad.isInitialized) pad.clear()
        if (isPassword(info)) windows.attachWindow(KeyboardWindow)
    }
    companion object {
        /** Delegates to the application-level policy (124); kept for existing call sites. */
        fun isPassword(info: EditorInfo?): Boolean =
            org.fcitx.fcitx5.android.input.PasswordFieldPolicy.isPassword(info)
    }
}
