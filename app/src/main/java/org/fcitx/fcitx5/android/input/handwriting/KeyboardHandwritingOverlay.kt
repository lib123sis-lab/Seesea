// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin

import android.content.Intent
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
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingModelStore
import org.fcitx.fcitx5.android.input.handwriting.offline.NeuralModel
import org.fcitx.fcitx5.android.input.handwriting.offline.RecognitionWorker
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.localizedResources

/** Explicit, temporary handwriting surface above a still-attached keyboard. */
internal class KeyboardHandwritingOverlay(
    private val service: FcitxInputMethodService,
    private val host: FrameLayout,
    private val candidateHost: FrameLayout,
    private val theme: Theme,
    private val tapTargetAt: (InkPad, Float, Float) -> View?,
    /** §11 M-28：底排行高（px），画板高度 = 键盘高 − 该值，露出真实符号/空格/⌫。 */
    private val bottomRowTop: () -> Int,
    private val isKeyboard: () -> Boolean,
    private val isPreeditEmpty: () -> Boolean,
) {
    private val context get() = host.context
    private val strings get() = context.localizedResources()
    private val main = Handler(Looper.getMainLooper())
    private val tool = InputToolPreferences.Tool.HANDWRITING
    private var active = false
    private var inkRevision = 0L
    private var worker: RecognitionWorker<NeuralModel>? = null
    private var stripTouched = false
    private var shownWords = emptyList<String>()
    private var candidateScroll: HorizontalScrollView? = null
    private var pad: InkPad? = null
    private var candidates: LinearLayout? = null
    private var opening: KeyboardHandwritingGate.State? = null
    private val recognizeTask = Runnable { recognize() }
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
        if (!KeyboardHandwritingGate.canOpen(current)) {
            val reason = if (current.preedit) R.string.keyboard_handwriting_finish_preedit
                else R.string.keyboard_handwriting_unavailable
            Toast.makeText(context, strings.getString(reason), Toast.LENGTH_SHORT).show()
            return false
        }
        opening = current
        active = true
        val recognizer = worker ?: RecognitionWorker(
            {
                val app = context.applicationContext
                KeyboardHandwritingModelGate.create(HandwritingModelStore.ready(app)) { NeuralModel(app) }
            }, ContextCompat.getMainExecutor(context)
        ).also { worker = it }
        recognizer.activate()
        val newPad = InkPad(context) { onInkChanged() }
        newPad.applyPalette(theme)
        newPad.background = null
        newPad.clipToOutline = false
        newPad.tapTargetAt = { x, y -> tapTargetAt(newPad, x, y) }
        newPad.onKeyTap = { key ->
            val opened = opening
            if (opened != null && isCurrent(KeyboardHandwritingGate.Stamp(opened, inkRevision))) {
                key.performClick()
            }
        }
        pad = newPad
        val chips = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(theme.keyboardColor)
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
        padParams.height = (host.height - bottomRowTop()).coerceAtLeast(0)
        host.addView(newPad, padParams)
        InputToolPreferences.preferences(context).registerOnSharedPreferenceChangeListener(toolListener)
        // Check availability without loading a model or touching storage on the UI thread.
        val stamp = KeyboardHandwritingGate.Stamp(current, inkRevision)
        val app = context.applicationContext
        sourceChecks.execute {
            val ready = runCatching { HandwritingModelStore.ready(app) }.getOrNull()
            if (ready == true) HandwritingPinyin.readingMap()
            main.post {
                if (isCurrent(stamp)) when (ready) {
                    false -> showDownloadPrompt(stamp)
                    null -> message(R.string.keyboard_handwriting_error)
                    true -> Unit
                }
            }
        }
        return true
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + 0.5f).toInt()
    private fun control(res: Int, action: () -> Unit) = TextView(context).apply {
        text = strings.getString(res)
        contentDescription = text
        gravity = Gravity.CENTER
        setTextColor(theme.keyTextColor)
        textSize = 13f
        minWidth = dp(48)
        setPadding(dp(4), 0, dp(4), 0)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(-2, -1)
    }

    private fun message(res: Int) {
        clearCandidates()
        Toast.makeText(context, strings.getString(res), Toast.LENGTH_SHORT).show()
    }

    private fun clearCandidates() {
        stripTouched = false
        shownWords = emptyList()
        candidates?.removeAllViews()
        candidateScroll?.visibility = View.GONE
    }

    private fun isCurrent(stamp: KeyboardHandwritingGate.Stamp): Boolean =
        active && KeyboardHandwritingGate.isCurrent(stamp, state(), inkRevision)

    private fun showDownloadPrompt(stamp: KeyboardHandwritingGate.Stamp) {
        candidates?.apply {
            removeAllViews()
            addView(control(R.string.i18n_models_hw_download_confirm) {
                if (isCurrent(stamp)) {
                    val intent = Intent(context, MainActivity::class.java).apply {
                        action = Intent.ACTION_RUN
                        putExtra(MainActivity.EXTRA_SETTINGS_ROUTE, SettingsRoute.HandwritingModels)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                    }
                    runCatching { context.startActivity(intent) }
                        .onSuccess { close() }
                        .onFailure { message(R.string.keyboard_handwriting_error) }
                }
            })
            addView(TextView(context).apply {
                text = strings.getString(R.string.i18n_models_hw_missing)
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(theme.keyTextColor)
                setPadding(dp(8), 0, dp(8), 0)
            }, LinearLayout.LayoutParams(-2, -1))
        }
        candidateScroll?.visibility = View.VISIBLE
    }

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
        if (pad?.hasInk() == true) main.postDelayed(recognizeTask, 550L)
    }

    private fun recognize() {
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
        var shownCandidate = false
        recognizer.submit({ model ->
            val ink = if (preprocess) HandwritingPreprocess.preprocess(raw.map { it.toList() })
                .map { it.toTypedArray() } else raw
            val result = model.recognizeFused(ink, true) { track ->
                val early = HandwritingFusion.fuse(HandwritingFusion.track(track), emptyList()).map { it.text }
                if (early.isNotEmpty()) main.post(RecognitionWorker.guardedCallback {
                    if (valid()) {
                        shownCandidate = true
                        render(early, stamp)
                    }
                })
            }
            HandwritingFusion.keyboardWords(result)
        }, { words ->
            if (valid()) {
                if (words.isNotEmpty()) render(words, stamp)
                else if (!shownCandidate) clearCandidates()
            }
        }, { error ->
            if (valid()) {
                if (error is KeyboardHandwritingModelMissing) showDownloadPrompt(stamp)
                else message(R.string.keyboard_handwriting_error)
            }
        })
    }

    private fun render(words: List<String>, stamp: KeyboardHandwritingGate.Stamp) {
        if (words.isEmpty()) return
        candidates?.apply {
            val engaged = stripTouched || (candidateScroll?.scrollX ?: 0) > 0 ||
                (0 until childCount).any { getChildAt(it).run { isPressed || isFocused || isAccessibilityFocused } }
            val next = HandwritingFusion.keyboardUpdate(shownWords, words, engaged)
            var kept = 0
            while (kept < minOf(childCount, shownWords.size, next.size) && shownWords[kept] == next[kept]) kept++
            if (childCount > kept) removeViews(kept, childCount - kept)
            if (shownWords.isEmpty()) candidateScroll?.scrollTo(0, 0)
            shownWords = next
            next.drop(kept).forEach { word ->
                val reading = HandwritingPinyin.annotate(word)
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    contentDescription = listOfNotNull(word, reading).joinToString(" ")
                    minimumWidth = dp(48)
                    setPadding(dp(8), 0, dp(8), 0)
                    addView(candidateLabel(word, 18f))
                    if (reading != null) addView(candidateLabel(reading, 10f))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        if (isCurrent(stamp)) {
                            pad?.clear()
                            service.commitText(word)
                            if (active) opening = state()
                        }
                    }
                }, LinearLayout.LayoutParams(-2, -1))
            }
        }
        candidateScroll?.visibility = View.VISIBLE
    }

    private fun candidateLabel(label: String, size: Float) = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(theme.keyTextColor)
        textSize = size
        includeFontPadding = false
        setSingleLine()
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        org.fcitx.fcitx5.android.input.keyboard.KeyboardTypeface.apply(this)
    }

    fun onEditorStateChanged() {
        val opened = opening ?: return
        val current = state()
        if (KeyboardHandwritingGate.isCurrent(KeyboardHandwritingGate.Stamp(opened, inkRevision), current, inkRevision)) return
        if (KeyboardHandwritingGate.isCurrent(KeyboardHandwritingGate.Stamp(opened.copy(edit = current.edit), inkRevision), current, inkRevision)) {
            opening = current
            pad?.clear()
        } else close()
    }

    /** Call on editor/window changes and input view disposal. */
    fun close() {
        if (!active) return
        active = false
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
        if (oldPad != null) host.removeView(oldPad)
        if (oldScroll != null) candidateHost.removeView(oldScroll)
    }

    internal fun pauseInk() = if (active) pad?.pause() else null
    internal fun resumeInk(saved: InkPad.Resume) { pad?.resume(saved) }

    private companion object {
        val sourceChecks = java.util.concurrent.ThreadPoolExecutor(
            0, 1, 1, java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.LinkedBlockingQueue(),
            { task -> Thread(task, "keyboard-handwriting-source").apply { isDaemon = true } },
        )
    }
}
