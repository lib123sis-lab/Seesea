// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin

import org.fcitx.fcitx5.android.input.candidates.NineKeyScript
import org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex

import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingFusion
import org.fcitx.fcitx5.android.input.handwriting.offline.NeuralModel
import org.fcitx.fcitx5.android.input.handwriting.offline.RecognitionWorker
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.utils.localizedResources

/** Explicit, temporary handwriting surface above a still-attached keyboard. */
internal class KeyboardHandwritingOverlay(
    private val service: FcitxInputMethodService,
    private val host: FrameLayout,
    private val candidateHost: FrameLayout,
    private val showStrip: (View, Boolean) -> Unit,
    private val theme: Theme,
    private val tapTargetAt: (InkPad, Float, Float) -> View?,
    /** Top edge of the bottom row, relative to the keyboard, in pixels. */
    private val bottomRowTop: () -> Int,
    private val isKeyboard: () -> Boolean,
    private val isPreeditEmpty: () -> Boolean,
) {
    private val context get() = host.context
    private val strings get() = context.localizedResources()
    private val main = Handler(Looper.getMainLooper())
    private val tool = InputToolPreferences.Tool.HANDWRITING
    private var active = false
    val isOpen get() = active
    private var inkRevision = 0L
    private var worker: RecognitionWorker<NeuralModel>? = null
    private var stripTouched = false
    private var shownWords = emptyList<String>()
    private var candidateScroll: HorizontalScrollView? = null
    private var pad: InkPad? = null
    private val resizePad = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        val height = bottomRowTop().coerceAtMost(host.height)
        val canvas = pad
        if (height > 0 && canvas != null && canvas.layoutParams.height != height) {
            canvas.layoutParams = canvas.layoutParams.apply { this.height = height }
        }
    }
    private var candidates: LinearLayout? = null
    private var opening: KeyboardHandwritingGate.State? = null
    private val recognizeTask = Runnable { recognize(false) }
    private val previewTask = Runnable { recognize(true) }
    private var previewTrack: List<org.fcitx.fcitx5.android.input.handwriting.offline.ZinniaModel.Match>? = null
    private val choices = InkSessionChoices()
    private var previousWord = ""
    private var previousSession = -1L
    private var previousEdit = -1L
    private val constrained get() = org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy.powerSave ||
        context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true
    private val toolListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == tool.key || key == InputToolPreferences.HANDWRITING_ON_KEYBOARD) main.post {
            if (active && (opening?.toolRevision != InputToolPreferences.revision(context, tool) ||
                    !InputToolPreferences.enabled(context, tool) ||
                    !InputToolPreferences.handwritingOnKeyboard(context))) close()
        }
    }

    private fun state() = KeyboardHandwritingGate.State(
        session = service.inputSessionId,
        edit = service.directEditGeneration,
        connection = service.currentInputConnection,
        toolRevision = InputToolPreferences.revision(context, tool),
        visible = service.isInputViewShown,
        keyboard = isKeyboard(),
        password = PasswordFieldPolicy.isPassword(service.currentInputEditorInfo),
        preedit = !isPreeditEmpty() || service.currentPreeditCode.isNotEmpty() ||
            !NineKeyLocalCandidates.preedit().isNullOrEmpty() ||
            !PreeditLifecycle.lastShownPreedit.isNullOrEmpty(),
        toolEnabled = InputToolPreferences.enabled(context, tool),
    )

    fun open(): Boolean {
        if (active) return true
        val current = state()
        if (!KeyboardHandwritingGate.canOpen(current)) return false
        opening = current
        active = true
        val recognizer = worker ?: RecognitionWorker(
            {
                val app = context.applicationContext
                HandwritingPinyin.readingMap()
                NeuralModel(app)
            }, ContextCompat.getMainExecutor(context)
        ).also { worker = it }
        recognizer.activate()
        val newPad = InkPad(context) { onInkChanged() }
        newPad.applyPalette(theme)
        newPad.background = null
        newPad.clipToOutline = false
        newPad.tapTargetAt = { x, y -> tapTargetAt(newPad, x, y) }
        newPad.backspace = InkBackspace(newPad, newPad::hasInk,
            remove = { newPad.undo() },
            clear = { newPad.clear() },
            done = { if (!newPad.hasInk()) close() })
        newPad.onKeyTap = { key ->
            val opened = opening
            if (opened != null && isCurrent(KeyboardHandwritingGate.Stamp(opened, inkRevision))) {
                close()
                key.performClick()
            }
        }
        pad = newPad
        val chips = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        candidates = chips
        val scroll = object : HorizontalScrollView(context) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) stripTouched = true
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            visibility = View.GONE
            addView(chips, FrameLayout.LayoutParams(-2, -1))
        }
        candidateScroll = scroll
        candidateHost.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        val padParams = FrameLayout.LayoutParams(-1, -1)
        padParams.height = bottomRowTop().coerceIn(0, host.height)
        host.addOnLayoutChangeListener(resizePad)
        host.addView(newPad, padParams)
        // Lay out the overlay before replaying the first touch.
        val exact = View.MeasureSpec.EXACTLY
        newPad.measure(View.MeasureSpec.makeMeasureSpec(host.width, exact),
            View.MeasureSpec.makeMeasureSpec(padParams.height, exact))
        newPad.layout(0, 0, host.width, padParams.height)
        InputToolPreferences.preferences(context).registerOnSharedPreferenceChangeListener(toolListener)
        return true
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
    private fun message(res: Int) {
        clearCandidates()
        close()
        Toast.makeText(context, strings.getString(res), Toast.LENGTH_SHORT).show()
    }

    private fun clearCandidates() {
        stripTouched = false
        shownWords = emptyList()
        candidates?.removeAllViews()
        candidateScroll?.let { showStrip(it, false) }
    }

    private fun isCurrent(stamp: KeyboardHandwritingGate.Stamp): Boolean =
        active && KeyboardHandwritingGate.isCurrent(stamp, state(), inkRevision)

    private fun onInkChanged() {
        if (!active) return
        val opened = opening ?: return close()
        if (!KeyboardHandwritingGate.isCurrent(KeyboardHandwritingGate.Stamp(opened, inkRevision), state(), inkRevision)) {
            close()
            return
        }
        inkRevision++
        worker?.cancelPending()
        main.removeCallbacks(recognizeTask)
        clearCandidates()
        main.removeCallbacks(previewTask)
        previewTrack = null
        val canvas = pad ?: return
        if (canvas.hasInk()) {
            val times = canvas.snapshotTimes()
            if (KeyboardInkTiming.preview(times.size, constrained)) main.postDelayed(previewTask, 220L)
            main.postDelayed(recognizeTask, KeyboardInkTiming.settle(times))
        }
    }

    private fun recognize(preview: Boolean) {
        val canvas = pad ?: return
        val recognizer = worker ?: return
        val current = state()
        val opened = opening ?: return
        if (!active || !KeyboardHandwritingGate.isCurrent(KeyboardHandwritingGate.Stamp(opened, inkRevision), current, inkRevision) || !canvas.hasInk()) {
            if (active && !KeyboardHandwritingGate.isCurrent(KeyboardHandwritingGate.Stamp(opened, inkRevision), current, inkRevision)) close()
            return
        }
        val stamp = KeyboardHandwritingGate.Stamp(current, inkRevision)
        val raw = canvas.snapshot()
        val preprocess = HandwritingPreferences.preprocessEnabled(context)
        fun valid() = isCurrent(stamp)
        val prepared = { if (preprocess) HandwritingPreprocess.preprocess(raw.map { it.toList() })
            .map { it.toTypedArray() } else raw }
        if (preview) {
            recognizer.submit({ model -> model.previewTrack(prepared()) }, { track ->
                if (valid()) {
                    previewTrack = track
                    val words = HandwritingFusion.fuse(HandwritingFusion.track(track), emptyList()).map { it.text }
                    if (words.isNotEmpty()) render(words, stamp)
                }
            }, { /* Final recognition remains scheduled even without the stroke model. */ })
            return
        }
        val cached = previewTrack
        val allowPersonal = PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo)
        val prior = if (allowPersonal && current.session == previousSession &&
            current.edit == previousEdit) previousWord else ""
        val density = context.resources.displayMetrics.density
        val groups = if (HandwritingPreferences.overlayWriting(context) && !constrained && raw.size >= 2)
            OverlaySegmentation.segment(canvas.overlayStrokes(),
                OverlaySegmentation.characterWidth(canvas.width / density, canvas.pageHeightPx / density))
        else emptyList()
        var shownCandidate = shownWords.isNotEmpty()
        recognizer.submit({ model ->
            val result = model.recognizeFused(prepared(), true, { track ->
                val early = HandwritingFusion.fuse(HandwritingFusion.track(track), emptyList()).map { it.text }
                if (early.isNotEmpty()) main.post(RecognitionWorker.guardedCallback {
                    if (valid()) {
                        shownCandidate = true
                        render(early, stamp)
                    }
                })
            }, cached)
            val connected = HandwritingFusion.connected(raw)
            val whole = if (prior.isNotEmpty() && HandwritingPreferences.rerankEnabled(context)) {
                HandwritingBigram.prepare(context.applicationContext)
                HandwritingFusion.keyboardWords(result, connected) { fused ->
                    val items = fused.map { HandwritingRerankItem(it.text, it.fused.toDouble(), it.share.toDouble()) }
                    val order = HandwritingRerank.rerank(items, prior, HandwritingBigram.scorer(),
                        HandwritingPreferences.rerankWeights(context)).map { it.text }
                    fused.sortedBy { order.indexOf(it.text).let { i -> if (i < 0) Int.MAX_VALUE else i } }
                }
            } else HandwritingFusion.keyboardWords(result, connected)
            // A pause alone can be a slow writer. Preserve the whole-pad leader.
            val phrases = if (groups.size in 2..5 && whole.none { it.codePointCount(0, it.length) >= groups.size }) {
                try {
                    HandwritingOverlayAssembly.assemble(groups.map { group ->
                        RecognitionWorker.checkCurrentJob()
                        val strokes = group.strokes.map { it.points.toTypedArray() }
                        val part = model.recognizeFused(strokes, true, null)
                        HandwritingOverlayAssembly.withCommon(part.common, part.image?.candidates.orEmpty().filter { it.text.codePointCount(0, it.text.length) == 1 }.map {
                            HandwritingOverlayAssembly.Item(it.text, it.ctcProbability ?:
                                (1.0 / (1.0 + kotlin.math.exp(-it.score))))
                        })
                    }, pairSupport = HandwritingRerank.pairSupport(
                        HandwritingPreferences.rerankEnabled(context))).map { it.text }
                } catch (_: IllegalArgumentException) { emptyList() }
            } else emptyList()
            val index = if (allowPersonal) UserShortcutIndex.current else null
            val combined = KeyboardInkTiming.combine(whole, phrases) { index?.containsInkWord(it) == true }
            HandwritingFusion.supplement(combined, result.additional) { it }.take(HandwritingFusion.SCROLLABLE_LIMIT)
        }, { words ->
            if (valid()) {
                if (words.isNotEmpty()) render(words, stamp)
                else if (!shownCandidate) clearCandidates()
            }
        }, {
            if (valid()) message(R.string.i18n_input_hw_recognize_failed)
        })
    }

    private fun render(words: List<String>, stamp: KeyboardHandwritingGate.Stamp) {
        if (words.isEmpty()) return
        candidates?.apply {
            val engaged = stripTouched || (candidateScroll?.scrollX ?: 0) > 0 ||
                (0 until childCount).any { getChildAt(it).run { isPressed || isFocused || isAccessibilityFocused } }
            val originals = words.associateBy { NineKeyScript.output(context, it) }
            val display = choices.order(service.inputSessionId,
                PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo), originals.keys.toList()) { it }
            val next = HandwritingFusion.keyboardUpdate(shownWords, display, engaged)
            var kept = 0
            while (kept < minOf(childCount, shownWords.size, next.size) && shownWords[kept] == next[kept]) kept++
            if (childCount > kept) removeViews(kept, childCount - kept)
            if (shownWords.isEmpty()) candidateScroll?.scrollTo(0, 0)
            shownWords = next
            next.drop(kept).forEach { word ->
                val original = originals[word] ?: word
                addView(TextView(context).apply {
                    text = handwritingLabel(word, original)
                    gravity = Gravity.CENTER
                    contentDescription = word
                    minimumWidth = dp(48)
                    setPadding(dp(12), 0, dp(12), 0)
                    includeFontPadding = false
                    maxLines = 2
                    setTextColor(theme.candidateTextColor)
                    background = org.fcitx.fcitx5.android.ui.common.candidateSurfaceDrawable(theme, false)
                    fitHandwritingLabel()
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        if (isCurrent(stamp)) {
                            val leader = shownWords.firstOrNull()
                            pad?.clear()
                            service.commitText(word)
                            choices.selected(service.inputSessionId, service.directEditGeneration,
                                PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo), leader, word)
                            close()
                            if (PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo)) {
                                previousSession = service.inputSessionId
                                previousEdit = service.directEditGeneration
                                previousWord = original.takeLast(1)
                            }
                        }
                    }
                }, LinearLayout.LayoutParams(-2, -1))
            }
        }
        candidateScroll?.let { showStrip(it, shownWords.isNotEmpty()) }
    }

    fun onEditorStateChanged() {
        val opened = opening ?: return
        val current = state()
        if (KeyboardHandwritingGate.isCurrent(KeyboardHandwritingGate.Stamp(opened, inkRevision), current, inkRevision)) return
        if (KeyboardHandwritingGate.isCurrent(KeyboardHandwritingGate.Stamp(opened.copy(edit = current.edit), inkRevision), current, inkRevision)) {
            opening = current
            previousWord = ""
            pad?.clear()
        } else close()
    }

    /** Call on editor/window changes and input view disposal. */
    fun close() {
        if (!active) return
        active = false
        previousWord = ""
        main.removeCallbacks(previewTask)
        previewTrack = null
        inkRevision++
        main.removeCallbacks(recognizeTask)
        InputToolPreferences.preferences(context).unregisterOnSharedPreferenceChangeListener(toolListener)
        worker?.release()
        val oldPad = pad
        val oldScroll = candidateScroll
        opening = null
        pad = null
        clearCandidates()
        candidates = null
        candidateScroll = null
        host.removeOnLayoutChangeListener(resizePad)
        if (oldPad != null) host.removeView(oldPad)
        if (oldScroll != null) candidateHost.removeView(oldScroll)
    }
}
