// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.fcitx.fcitx5.android.data.theme.ToolPhase

import org.fcitx.fcitx5.android.data.theme.barInk
import org.fcitx.fcitx5.android.data.translation.HyHistory
import android.content.ClipData
import android.content.ClipboardManager
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.deleteAroundCursor
import android.text.Editable
import android.text.InputType
import android.text.method.ScrollingMovementMethod
import android.view.View
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.widget.*
import androidx.core.widget.doAfterTextChanged
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.translation.HyPrompt
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.design.KeyMotion
import java.util.Locale
import org.fcitx.fcitx5.android.ui.main.settings.PillLanguageOrder
import org.fcitx.fcitx5.android.utils.withAppLocale

internal class TranslationPanel(
    private val ime: FcitxInputMethodService,
    private val slot: FrameLayout,
    private val rail: FrameLayout,
    private val speakers: List<ImageButton>,
    private val initial: String,
    private val live: org.fcitx.fcitx5.android.input.LiveEditorOutput,
    private val close: () -> Unit,
    insert: (String) -> Unit
) {
    private val ctx = slot.context.withAppLocale()
    private val theme = ThemeManager.activeTheme
    private val options = org.fcitx.fcitx5.android.data.translation.HyOptions(ctx)
    private val prefs = options.prefs
    // A tone chosen from the bar belongs to this panel only, never to dictation or settings.
    private var sessionTone: Int? = null
    private val selected = initial.isNotBlank()
    private var awaitingAction = selected
    private var selectionLanguage: Int? = null
    private var replacementApplied = false
    private var disposed = false
    private var from = options.pair.first
    private var to = options.pair.second
    private val displayLocale = options.locale
    private val names = options.names
    private val speaker = TranslationSpeech(ctx.applicationContext, ::updateSpeaker) {
        guide?.showPhase(ToolPhase.ERROR)
        toast(R.string.hy_no_voice)
    }
    private val clipboard = ctx.getSystemService(ClipboardManager::class.java)
    private val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val barTextColor = theme.barInk
    private val emphasis = barTextColor
    private val secondary = barTextColor
    private val languages = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPaddingRelative(dp(8), 0, 0, 0)
    }
    private var visibleReading: CharSequence = ""
    private val source = object : EditText(ctx) {
        private var touchedOffset = -1

        override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
            if (event.actionMasked == android.view.MotionEvent.ACTION_UP) {
                touchedOffset = getOffsetForPosition(event.x, event.y)
            }
            return super.onTouchEvent(event)
        }

        override fun performClick(): Boolean {
            if (touchedOffset >= 0 && BaseInputConnection.getComposingSpanStart(text) < 0) {
                setSelection(touchedOffset.coerceAtMost(length()))
            }
            touchedOffset = -1
            return super.performClick()
        }

        override fun onSelectionChanged(start: Int, end: Int) {
            super.onSelectionChanged(start, end)
            if (end >= 0 && isAttachedToWindow) {
                ime.syncDraftSelection(end)
                if (visibleReading.isNotEmpty()) showPreedit(visibleReading)
                else bringPointIntoView(end)
                invalidate()
            }
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            if (selectionStart == selectionEnd) drawDraftCaret(canvas, selectionEnd)
        }
    }.apply {
        isCursorVisible = false
        isClickable = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        showSoftInputOnFocus = false
        isFocusable = false
        isLongClickable = false
        setText(initial)
        setSelection(length())
        setTextSize(16f)
        setHint(R.string.hy_source)
        setTextColor(barTextColor)
        setHintTextColor(secondary)
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        background = null
        setPaddingRelative(dp(10), 0, dp(4), 0)
    }
    // Display-only. The composing syllables must never become part of the translation request.
    private var readingEnd = 0
    private val composingRow = object : TextView(ctx) {
        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            drawDraftCaret(canvas, readingEnd)
        }
    }.apply {
        visibility = View.GONE
        textSize = 16f
        setTextColor(barTextColor)
        setLinkTextColor(emphasis)
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setPaddingRelative(dp(10), 0, dp(4), 0)
        movementMethod = android.text.method.LinkMovementMethod.getInstance()
        setOnLongClickListener { source.performLongClick() }
    }

    fun moveCaret(delta: Int) {
        val draft = source.text
        var at = source.selectionEnd.coerceIn(0, draft.length)
        repeat(kotlin.math.abs(delta.coerceIn(-draft.length, draft.length))) {
            at = if (delta < 0) android.text.TextUtils.getOffsetBefore(draft, at)
                else android.text.TextUtils.getOffsetAfter(draft, at)
        }
        source.setSelection(at)
    }

    fun showPreedit(reading: CharSequence) {
        visibleReading = reading
        if (reading.isEmpty() || BaseInputConnection.getComposingSpanStart(source.text) >= 0) {
            composingRow.visibility = View.GONE
            composingRow.text = ""
            source.visibility = View.VISIBLE
            scheduleLayout()
            return
        }
        val draft = source.text.toString()
        val at = source.selectionEnd.coerceIn(0, draft.length)
        val display = android.text.SpannableStringBuilder(draft.take(at))
        if (at > 0) display.append(' ')
        val start = display.length
        display.append(reading)
        val end = display.length
        display.setSpan(android.text.style.ForegroundColorSpan(emphasis), start, end,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        display.setSpan(android.text.style.UnderlineSpan(), start, end,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        display.append(draft.substring(at))
        readingEnd = end
        composingRow.text = display
        source.visibility = View.INVISIBLE
        composingRow.visibility = View.VISIBLE
        scheduleLayout()
    }

    val connection = object : BaseInputConnection(source, true) {
        override fun getEditable(): Editable = source.text
        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return true
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> return deleteAroundCursor(1, 0)
                KeyEvent.KEYCODE_DPAD_LEFT -> moveCaret(-1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> moveCaret(1)
                KeyEvent.KEYCODE_ENTER -> commitText("\n", 1)
                else -> if (event.unicodeChar > 0) commitText(String(Character.toChars(event.unicodeChar)), 1)
            }
            return true
        }
        override fun performEditorAction(actionCode: Int): Boolean {
            runTranslation()
            return true
        }
    }
    private val output = TextView(ctx).apply {
        setTextColor(theme.barInk)
        textSize = 16f
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        movementMethod = ScrollingMovementMethod()
        setPadding(dp(12), 0, dp(12), 0)
    }
    private val left = languageButton { choose(true) }
    private val guide = if (ThemeManager.isPenguin(theme)) {
        org.fcitx.fcitx5.android.data.theme.MascotArtworkView(ctx).apply {
            hideWhenOriginal = true
            requiresInputSession = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            showPhase(ToolPhase.TRANSLATE_READY)
        }
    } else null
    private val swap = languageButton { change(to, from) }
    private val right = languageButton { choose(false) }
    private val progress = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
        isIndeterminate = true
        indeterminateTintList = android.content.res.ColorStateList.valueOf(emphasis)
    }
    private var result: String? = null
    private fun updateSpeaker() {
        val playing = speaker.playing
        if (playing || result != null) guide?.showPhase(when {
            speaker.audible -> ToolPhase.LISTENING
            playing -> ToolPhase.PREPARING
            else -> ToolPhase.READING
        })
        speakers.forEach { button ->
            button.setImageResource(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_lock_silent_mode_off)
            button.contentDescription = str(if (playing) R.string.i18n_input_voice_stop else R.string.hy_speak)
            button.visibility = if (result.isNullOrBlank()) View.GONE else View.VISIBLE
        }
    }

    private val revision = DraftRevision()
    private val automatic = Runnable {
        if (root.isShown && !ime.draftComposing() &&
            BaseInputConnection.getComposingSpanStart(source.text) < 0) runTranslation()
    }
    private val client = TranslationClient(ctx.applicationContext, onPartial = { prefix ->
        if (!selected && !live.preview(prefix)) showFallback(prefix)
        if (live.interrupted) guide?.showPhase(ToolPhase.REVIEW)
    }) { value, error ->
        result = value
        if (!value.isNullOrBlank() && root.isShown && !disposed && !clientConserving()) {
            speaker.prepare(HyPrompt.languages[selectionLanguage ?: to])
        }
        updateSpeaker()
        if (value != null) {
            if (selected) showFallback(str(R.string.hy_review_tap) + "  " + value)
            else if (!live.preview(value)) showFallback(value)
        }
        if (value != null && !live.interrupted && root.isShown && canSaveHistory()) {
            historyPending = true
            root.postDelayed(saveHistory, 2500L)
        }
        if (value == null) {
            clearFallback()
            if (live.touched) live.preview(initial)
        }
        guide?.showPhase(when {
            value.isNullOrBlank() -> ToolPhase.ERROR
            live.interrupted -> ToolPhase.REVIEW
            else -> ToolPhase.READY
        })
        render(if (value == null) error else R.string.hy_result)
    }

    private fun clientConserving(): Boolean = client.conserving()

    private var historyPending = false
    private var requestHistoryRevision = -1L
    private var historyDraft = HyHistory.Draft()
    private var historyDirection = -2 to -2
    private var historySavedAt = 0L
    private fun canSaveHistory() =
        requestHistoryRevision == HyHistory.revision() && HyHistory.enabled(ctx) &&
        org.fcitx.fcitx5.android.input.PasswordFieldPolicy.allowsLearning(ime.currentInputEditorInfo)

    private val saveHistory = Runnable {
        val final = result
        if (historyPending && final != null && canSaveHistory()) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - historySavedAt > 15_000L) historyDraft = HyHistory.Draft()
            HyHistory.add(ctx.applicationContext, source.text.toString(), final, historyDraft)
            historySavedAt = now
        }
        historyPending = false
    }

    private fun showFallback(value: String) {
        output.text = value
        if (output.visibility == View.VISIBLE) return
        output.visibility = View.VISIBLE
        updatePanelHeight()
    }

    private fun clearFallback() {
        if (output.visibility == View.GONE) return
        output.visibility = View.GONE
        output.text = ""
        updatePanelHeight()
    }

    private val row = FrameLayout(ctx)
    private var expanded = false
    private var layoutPending = false
    private val shrink = Runnable { layoutDraft(allowShrink = true) }
    private val refresh = Runnable {
        layoutPending = false
        layoutDraft(allowShrink = false)
    }

    private fun scheduleLayout() {
        if (layoutPending) return
        layoutPending = true
        root.postOnAnimation(refresh)
    }

    private fun layoutDraft(allowShrink: Boolean) {
        if (!root.isShown) return
        val composing = composingRow.visibility == View.VISIBLE
        val field: TextView = if (composing) composingRow else source
        val lines = field.layout ?: return
        if (lines.lineCount <= 2) expanded = false
        val next = DraftViewport.height(lines.lineCount, expanded, field.lineHeight, dp(48), dp(24))
        val params = row.layoutParams
        if (next >= params.height) root.removeCallbacks(shrink)
        if (next < params.height && !allowShrink) {
            root.removeCallbacks(shrink)
            root.postDelayed(shrink, 180L)
        } else if (params.height != next) {
            params.height = next
            row.layoutParams = params
            updatePanelHeight()
        }
        val caret = if (composing) readingEnd else source.selectionEnd
        if (caret in 0..lines.text.length) field.bringPointIntoView(caret)
    }

    private fun updatePanelHeight() {
        val target = row.layoutParams.height + if (output.visibility == View.VISIBLE) dp(52) else 0
        if (target == root.minimumHeight) return
        root.minimumHeight = target
        ime.resizeTranslation()
    }

    private fun installSwipe(field: TextView) {
        var x = 0f
        var y = 0f
        var handled = false
        field.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    x = event.x
                    y = event.y
                    handled = false
                }
                android.view.MotionEvent.ACTION_MOVE -> if (!handled && field.lineCount > 2) {
                    val dy = event.y - y
                    if (kotlin.math.abs(dy) > maxOf(dp(24).toFloat(), kotlin.math.abs(event.x - x)) &&
                        ((!expanded && dy < 0) || (expanded && dy > 0 && !field.canScrollVertically(-1)))) {
                        field.cancelLongPress()
                        expanded = dy < 0
                        handled = true
                        layoutDraft(allowShrink = true)
                    }
                }
                android.view.MotionEvent.ACTION_UP -> if (handled) {
                    val cancel = android.view.MotionEvent.obtain(event)
                    cancel.action = android.view.MotionEvent.ACTION_CANCEL
                    field.onTouchEvent(cancel)
                    cancel.recycle()
                    return@setOnTouchListener true
                }
            }
            false
        }
    }

    init {
        speakers.forEach { button ->
            button.setColorFilter(barTextColor)
            button.setOnClickListener {
                if (speaker.playing) speaker.stop()
                else result?.let { speaker.read(it, HyPrompt.languages[selectionLanguage ?: to]) }
            }
        }
        updateSpeaker()
        output.visibility = View.GONE
        output.setTextColor(barTextColor)
        output.setOnClickListener {
            val value = result ?: return@setOnClickListener
            if (!selected) {
                if (!live.interrupted) insert(value)
            } else if (replacementApplied) {
                if (live.preview(initial)) {
                    replacementApplied = false
                    showFallback(str(R.string.hy_review_tap) + "  " + value)
                } else toast(R.string.hy_change)
            } else {
                ime.showDialog(materialDialogBuilder(ctx).setTitle(str(R.string.hy_selected))
                    .setMessage(value)
                    .setPositiveButton(R.string.hy_replace) { _, _ ->
                        if (!disposed && root.isShown && value == result && live.preview(value)) {
                            replacementApplied = true
                            showFallback(str(R.string.undo))
                        } else toast(R.string.hy_change)
                    }.setNegativeButton(android.R.string.cancel, null).create())
            }
        }
        root.minimumHeight = dp(48)
        root.setPaddingRelative(dp(KawaiiBarComponent.LANGUAGE_WIDTH), 0, dp(8), 0)
        bindLanguages()
        guide?.let { art ->
            // Keep the whole language swap target, including the illustration, tappable.
            val params = swap.layoutParams
            languages.removeView(swap)
            val group = FrameLayout(ctx)
            group.addView(swap, FrameLayout.LayoutParams(-1, -1))
            swap.setPaddingRelative(dp(20), 0, 0, 0)
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeWithDefaults(swap,
                androidx.core.widget.TextViewCompat.AUTO_SIZE_TEXT_TYPE_NONE)
            swap.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 16f)
            group.addView(art, FrameLayout.LayoutParams(dp(22), dp(26), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                marginStart = dp(3)
            })
            languages.addView(group, 1, params)
        }
        swap.text = "⇅"
        swap.contentDescription = str(R.string.hy_swap)
        swap.setOnLongClickListener {
            chooseTone()
            true
        }
        rail.addView(languages, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(0, dp(3), 0, dp(3))
        })
        rail.addView(divider(), FrameLayout.LayoutParams(dp(1), -1, Gravity.END).apply {
            setMargins(0, dp(10), 0, dp(10))
        })
        source.setOnLongClickListener {
            val items = mutableListOf(R.string.hy_paste, R.string.hy_voice_mode, R.string.hy_style)
            if (selected) items.add(0, R.string.hy_selected)
            if (source.length() > 0) items.add(R.string.hy_clear)
            if (result != null) items.add(R.string.hy_copy)
            if (client.busy) items.add(R.string.hy_cancel)
            ime.showDialog(materialDialogBuilder(ctx).setItems(items.map(::str).toTypedArray()) { _, index ->
                if (!root.isShown) return@setItems
                when (items[index]) {
                    R.string.hy_selected -> source.post { if (root.isShown && !disposed) chooseSelectionAction() }
                    R.string.hy_style -> source.post { if (root.isShown) chooseTone() }
                    R.string.hy_clear -> {
                        clearDraft()
                    }
                    R.string.hy_paste -> {
                        val value = clipboard?.primaryClip?.let { if (it.itemCount > 0) it.getItemAt(0).text else null }
                        if (value.isNullOrBlank()) toast(R.string.hy_empty)
                        else {
                            connection.commitText(value.toString(), 1)
                            ime.syncDraftSelection(source.selectionEnd)
                        }
                    }
                    R.string.hy_voice_mode -> {
                        speaker.stop()
                        ime.startTranslationVoice()
                    }
                    R.string.hy_copy -> result?.let {
                        clipboard?.setPrimaryClip(ClipData.newPlainText("", it))
                        if (android.os.Build.VERSION.SDK_INT < 33) toast(R.string.hy_copied)
                    }
                    R.string.hy_cancel -> invalidateResult()
                }
            }.create())
            true
        }
        listOf(source, composingRow).forEach { field ->
            row.addView(field, FrameLayout.LayoutParams(-1, -1).apply { marginEnd = dp(48) })
            installSwipe(field)
            field.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> scheduleLayout() }
        }
        row.addView(TextView(ctx).apply {
            text = "×"
            textSize = 25f
            setTextColor(secondary)
            gravity = Gravity.CENTER
            contentDescription = str(R.string.hy_close)
            setOnClickListener { close() }
        }, FrameLayout.LayoutParams(dp(48), -1, Gravity.END))
        row.addView(divider(), FrameLayout.LayoutParams(-1, dp(1), Gravity.BOTTOM).apply {
            marginEnd = dp(10)
        })
        row.addView(progress, FrameLayout.LayoutParams(-1, dp(3), Gravity.BOTTOM))
        root.addView(row, -1, dp(48))
        root.addView(output, -1, dp(52))
        source.doAfterTextChanged {
            scheduleLayout()
            onKeyboardInput()
            source.post {
                if (root.isShown && source.selectionEnd >= 0) {
                    source.bringPointIntoView(source.selectionEnd)
                    ime.syncDraftSelection(source.selectionEnd)
                }
            }
        }
        slot.addView(root, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
        slot.visibility = View.VISIBLE
        onKeyboardInput()
        if (selected) root.post { if (root.isShown && !disposed && awaitingAction) chooseSelectionAction() }
    }

    private fun chooseSelectionAction() {
        val tones = str(R.string.hy_tone).split(",")
        val styles = listOf(0, 3, 2, 1)
        val labels = listOf(str(R.string.hy_polish), tones[3], tones[2], tones[1], str(R.string.hy_translate))
        ime.showDialog(materialDialogBuilder(ctx).setTitle(str(R.string.hy_selected))
            .setOnCancelListener {
                if (awaitingAction && !disposed && root.isShown) close()
            }
            .setItems(labels.toTypedArray()) { _, index ->
                if (!root.isShown || disposed || live.interrupted) return@setItems
                sessionTone = styles.getOrNull(index)
                selectionLanguage = if (sessionTone == null) null else
                    org.fcitx.fcitx5.android.data.translation.HyRewrite.selectedLanguage(source.text.toString(), from)
                awaitingAction = false
                bindLanguages()
                invalidateResult()
                onKeyboardInput()
            }.create())
    }

    private fun str(id: Int) = ctx.getString(id)
    private fun dp(n: Int) = (n * ctx.resources.displayMetrics.density + .5f).toInt()
    private fun divider() = View(ctx).apply {
        setBackgroundColor(barTextColor)
        alpha = .14f
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private fun toast(id: Int) = Toast.makeText(ctx, id, Toast.LENGTH_SHORT).show()

    private fun languageButton(tap: () -> Unit) = TextView(ctx).also { item ->
        item.setTextColor(emphasis)
        item.textSize = 15f
        item.isSingleLine = true
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(item, 9, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        item.gravity = Gravity.CENTER
        item.setOnClickListener {
            KeyMotion.press(item, true)
            item.postDelayed({ KeyMotion.press(item, false) }, 65L)
            tap()
        }
        languages.addView(item, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun bindLanguages() {
        fun label(index: Int): String {
            val code = HyPrompt.languages[index]
            return if (displayLocale.language == "zh") HyPrompt.shortNames[index]
            else if (code == "zh-Hant") "繁" else code.uppercase(Locale.ROOT)
        }
        selectionLanguage?.let {
            left.text = label(it)
            right.text = label(it)
            left.contentDescription = names[it]
            right.contentDescription = names[it]
            return
        }
        left.text = if (options.auto()) "A" else label(from)
        left.contentDescription = if (options.auto()) str(R.string.hy_detect) else names[from]
        right.text = label(to)
        right.contentDescription = names[to]
    }

    private fun chooseTone() {
        val labels = listOf(str(R.string.automatic)) + str(R.string.hy_tone).split(",")
        ime.showDialog(materialDialogBuilder(ctx).setTitle(str(R.string.hy_style))
            .setSingleChoiceItems(labels.toTypedArray(), (sessionTone ?: -1) + 1) { dialog, position ->
                dialog.dismiss()
                if (!root.isShown) return@setSingleChoiceItems
                val next = (position - 1).takeIf { it >= 0 }
                if (next == sessionTone) return@setSingleChoiceItems
                sessionTone = next
                invalidateResult()
                onKeyboardInput()
            }.create())
    }

    private fun choose(first: Boolean) {
        val builder = materialDialogBuilder(ctx)
        val owner = builder.context
        val current = if (!first) to else if (options.auto()) -1 else from
        val density = owner.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + .5f).toInt()
        // Match the previous Material list: seven 48dp language rows, 8dp insets,
        // and one fixed detection row on the source side. Scroll the rest inside it.
        val body = LinearLayout(owner).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(8), dp(8))
        }
        val dialog = builder.setView(body).create()
        fun pick(index: Int) {
            dialog.dismiss()
            if (!root.isShown || disposed) return
            if (selectionLanguage != null) invalidateResult()
            selectionLanguage = null
            awaitingAction = false
            if (first) prefs.edit().putBoolean("auto", index < 0).apply()
            when {
                index < 0 -> {
                    bindLanguages()
                    onKeyboardInput()
                }
                first -> change(index, to)
                else -> change(from, index)
            }
        }
        if (first) body.addView(androidx.appcompat.widget.AppCompatTextView(owner).apply {
            text = str(R.string.hy_detect)
            gravity = Gravity.CENTER_VERTICAL
            textSize = 16f
            isSelected = current == -1
            setOnClickListener { pick(-1) }
        }, LinearLayout.LayoutParams(-1, dp(48)))
        val order = PillLanguageOrder(names, options.languageOrder, current, ::pick, options::setOrder)
        body.addView(order.view(owner), LinearLayout.LayoutParams(-1, dp(48) * 7, 1f))
        ime.showDialog(dialog)
    }

    private fun change(a: Int, b: Int) {
        if (selectionLanguage != null) invalidateResult()
        selectionLanguage = null
        awaitingAction = false
        val swapping = a != b && a == to && b == from
        if (swapping) prefs.edit().putBoolean("auto",false).apply()
        val reverse = if (swapping) result else null
        if (swapping && !org.fcitx.fcitx5.android.design.MotionSpec.reduceMotion(ctx)) {
            swap.animate().cancel()
            // Pivot the arrow itself rather than swinging the padded label across the penguin.
            swap.pivotX = (swap.width + swap.paddingLeft - swap.paddingRight) * .5f
            swap.rotation = -180f
            swap.animate().rotation(0f).setDuration(160L).start()
        }
        from = a
        to = b
        prefs.edit().putInt("from", a).putInt("to", b).apply()
        bindLanguages()
        onKeyboardInput()
        if (reverse != null) {
            ime.resetDraft()
            source.setText(reverse)
            source.setSelection(reverse.length)
        }
    }

    fun clearDraft() {
        if (disposed) return
        replaceFromClipboard("")
        showPreedit("")
    }

    /** Use the chosen history item, not the current system clip or host selection. */
    fun replaceFromClipboard(text: String) {
        ime.resetDraft()
        awaitingAction = false
        selectionLanguage = null
        sessionTone = null
        historyDraft = HyHistory.Draft()
        invalidateResult()
        source.setText(text)
        source.setSelection(source.length())
        ime.syncDraftSelection(source.selectionEnd)
    }

    fun onKeyboardInput() {
        val changed = revision.changed(source.text, if (options.auto()) -1 else from, to,
            android.os.SystemClock.uptimeMillis())
        if (changed) {
            if (source.text.isBlank()) historyDraft = HyHistory.Draft()
            invalidateResult()
        }
        // Preedit-only events must not erase the translated span, stop TTS, or cancel
        // an unchanged request. Re-arm the timer after composition ends if needed.
        if (awaitingAction || disposed || source.text.isBlank() || result != null || client.busy) return
        root.removeCallbacks(automatic)
        if (source.text.length <= HyPrompt.DOCUMENT_LIMIT && source.text.any(Char::isLetter)) client.prepare()
        root.postDelayed(automatic, revision.pause(client.conserving()))
    }

    private fun runTranslation() {
        root.removeCallbacks(automatic)
        if (client.busy) {
            invalidateResult()
            return
        }
        val text = source.text.toString()
        if (text.isBlank()) return
        if (text.length > HyPrompt.DOCUMENT_LIMIT) return render(R.string.hy_too_long)
        if (ime.draftComposing() || BaseInputConnection.getComposingSpanStart(source.text) >= 0) {
            toast(R.string.hy_choose)
            return
        }
        result = null
        val direction = selectionLanguage?.let { it to it } ?: Pair(if (options.auto()) -1 else from, to)
        if (direction != historyDirection || requestHistoryRevision != HyHistory.revision()) historyDraft = HyHistory.Draft()
        historyDirection = direction
        requestHistoryRevision = if (HyHistory.enabled(ctx)) HyHistory.revision() else -1L
        guide?.showPhase(if (direction.first == direction.second) ToolPhase.REWRITING else ToolPhase.TRANSLATING)
        client.request(direction.first, direction.second, text, sessionTone)
        render()
    }

    private fun invalidateResult() {
        replacementApplied = false
        historyPending = false
        root.removeCallbacks(saveHistory)
        root.removeCallbacks(automatic)
        speaker.stop()
        client.cancel()
        guide?.showPhase(ToolPhase.TRANSLATE_READY)
        if (live.touched) live.preview(initial)
        clearFallback()
        if (result != null) {
            result = null
            updateSpeaker()
        }
        render()
    }

    private fun render(hint: Int = R.string.hy_result) {
        if (hint != R.string.hy_result) toast(hint)
        progress.visibility = if (client.busy) View.VISIBLE else View.GONE
    }

    fun dispose() {
        disposed = true
        root.removeCallbacks(saveHistory)
        saveHistory.run()
        root.removeCallbacks(automatic)
        root.removeCallbacks(shrink)
        root.removeCallbacks(refresh)
        speaker.close()
        speakers.forEach {
            it.visibility = View.GONE
            it.setOnClickListener(null)
        }
        guide?.showPhase(null)
        client.close()
        if (result != null && (!selected || replacementApplied)) live.finish(result) else live.rollback()
        slot.visibility = View.GONE
        slot.removeAllViews()
        rail.removeAllViews()
    }
}
