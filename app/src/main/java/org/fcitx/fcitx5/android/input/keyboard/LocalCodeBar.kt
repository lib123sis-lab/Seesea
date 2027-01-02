// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.theme.panelFill
import android.view.Gravity
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyScript
import org.fcitx.fcitx5.android.data.theme.barInk
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.theme.Theme
import java.util.concurrent.Executors

/** The pending code belongs to a single keyboard attachment and editor session. */
internal class LocalCodeBar(
    private val bar: org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent,
    private val mode: KeyboardMode,
    private val theme: Theme,
    private val matchesEditor: (String) -> Boolean,
    private val valid: () -> Boolean,
    private val commit: (String) -> Unit
) {
    private val host = bar.view
    private val context = host.context
    private val completion = !mode.localCode
    private val barHeight = (44 * context.resources.displayMetrics.density).toInt()
    private val row = LinearLayout(context)
    private val viewport = HorizontalScrollView(context).apply {
        setBackgroundColor(theme.barColor.panelFill())
        isHorizontalScrollBarEnabled = false
        visibility = android.view.View.GONE
        addView(row)
    }
    private val font = android.graphics.Paint()
    private fun visible(text: String): Boolean {
        if (HiddenCandidates.isHidden(text)) return false
        var i = 0
        while (i < text.length) {
            val end = i + Character.charCount(text.codePointAt(i))
            if (!font.hasGlyph(text.substring(i, end))) return false
            i = end
        }
        return true
    }
    private var disposed = false
    private var raw = ""
    private var previousWord = ""
    private var precedingWord = ""
    private var acceptedWord = ""
    @Volatile private var phraseRevision = 0
    val pending get() = raw.isNotEmpty()
    // Completion prefixes are already in the editor. Only local codes are still pending.
    val pendingEditText: String? get() = if (pending && !completion) code else null
    private var table: CodeTable? = null
    private var failed = false
    private var choices = emptyList<String>()
    private var revision = 0
    private val japanese get() = mode == KeyboardMode.Japanese
    private val korean get() = mode == KeyboardMode.Korean
    private val strokes get() = mode == KeyboardMode.Stroke
    private var renderedTraditional = false

    fun refreshScript() {
        if (pending && !disposed && (strokes || mode == KeyboardMode.Wubi) &&
            renderedTraditional != NineKeyScript.isTraditional && valid()) refresh()
    }
    private val code get() = when (mode) {
        KeyboardMode.Japanese -> EastAsianText.japanese(raw)
        KeyboardMode.Korean -> EastAsianText.korean(raw)
        KeyboardMode.Stroke -> raw.map { "一丨丿丶乛"["hspnz".indexOf(it)] }.joinToString("")
        else -> raw
    }

    fun attach() {
        host.addView(viewport, FrameLayout.LayoutParams(-1, -1))
        refresh()
        if (!korean) {
            val assets = context.applicationContext.assets
            loader.execute {
                val loaded = runCatching {
                    tables.getOrPut(mode) {
                        if (mode.id == "stroke") CodeTable.sharedStrokes { assets.open("keyboards/stroke.bin") }
                        else CodeTable(assets.open("keyboards/${mode.id}.bin"))
                    }
                }.getOrNull()
                host.post {
                    if (!disposed) {
                        table = loaded
                        failed = loaded == null
                        refresh()
                    }
                }
            }
        }
    }

    fun dispose() {
        disposed = true
        phraseRevision++
        raw = ""
        bar.showLocalStrip(viewport, false)
        host.removeView(viewport)
    }

    private fun add(text: String, select: (() -> Unit)? = null) {
        val stamp = revision
        row.addView(TextView(context).apply {
            this.text = text
            textSize = if (select == null) 14f else 19f
            setTextColor(theme.barInk)
            gravity = Gravity.CENTER
            minWidth = barHeight
            setPadding(barHeight/4, 0, barHeight/4, 0)
            if (select != null) setOnClickListener {
                if (!disposed && valid() && stamp == revision) select()
            }
        }, LinearLayout.LayoutParams(-2, -1))
    }

    private fun refresh() {
        revision++
        phraseRevision++
        row.removeAllViews()
        viewport.scrollTo(0, 0)
        choices = emptyList()
        bar.showLocalStrip(viewport, raw.isNotEmpty())
        if (raw.isEmpty()) return
        if (completion) {
            val prefix = raw
            val matches = InflectedCompletion.rank(mode.id, previousWord, prefix,
                table?.lookup(prefix.lowercase(), false).orEmpty(), precedingWord).filterNot(HiddenCandidates::isHidden)
            if (matches.isEmpty()) {
                bar.showLocalStrip(viewport, false)
                return
            }
            add("×") { clear() }
            for (word in matches) {
                if (word.length <= prefix.length) continue
                val suffix = word.drop(prefix.length).let {
                    if (prefix.length > 1 && prefix.all(Char::isUpperCase)) it.uppercase() else it
                }
                add(prefix + suffix) {
                    val validPrefix = matchesEditor(prefix)
                    if (validPrefix) {
                        commit(suffix)
                        acceptedWord = prefix + suffix
                        raw = ""
                        refresh()
                    } else clear()
                }
            }
            return
        }
        val text = code
        choices = when {
            korean -> listOf(text)
            japanese -> {
                val dictionary = table
                val basic = linkedSetOf(text)
                if (dictionary != null) {
                    basic.addAll(dictionary.lookup(text, false).filterNot(HiddenCandidates::isHidden).take(4))
                    val expected = phraseRevision
                    loader.execute {
                        if (expected != phraseRevision) return@execute
                        val result = dictionary.japanese(text).filterNot { it != text && HiddenCandidates.isHidden(it) }
                        host.post {
                            if (!disposed && expected == phraseRevision && valid() && result.size > choices.size) {
                                val extra = result.drop(choices.size)
                                choices = result
                                extra.forEach { value -> add(value) { finish(value) } }
                            }
                        }
                    }
                }
                basic.add(EastAsianText.katakana(text))
                basic.toList()
            }
            else -> {
                // The shape tables bypass fcitx. Tap, space and automatic Wubi commit
                // all consume the same list, so convert it only once, after lookup.
                val words = table?.lookup(raw, accept = ::visible).orEmpty()
                renderedTraditional = NineKeyScript.isTraditional
                if (renderedTraditional) words.map { NineKeyScript.output(context, it) }.distinct()
                else words
            }
        }
        add("×") { clear() }
        if (!japanese && !korean) add(text)
        if (table == null && !korean) add(if (failed) "⚠" else "…")
        else if (choices.isEmpty()) add("—")
        fun page(offset: Int) {
            choices.drop(offset).take(32).forEach { value -> add(value) { finish(value) } }
            if (choices.size > offset + 32) add("›") {
                row.removeViewAt(row.childCount - 1)
                page(offset + 32)
            }
        }
        page(0)
    }

    private fun clear() {
        previousWord = ""
        precedingWord = ""
        acceptedWord = ""
        raw = ""
        refresh()
    }

    private fun finish(text: String) {
        if (valid() && !disposed) commit(text)
        clear()
    }

    fun handle(action: KeyAction, literal: Boolean = false): Boolean {
        if (disposed || !valid()) return false
        // A user-defined literal such as "h" is not a horizontal stroke or a Japanese
        // syllable. Finish the pending sequence once, then let the editor insert the literal.
        if (literal && action is KeyAction.CommitAction) {
            if (completion) clear() else if (pending) finish(choices.firstOrNull() ?: code)
            return false
        }
        // Leave the reading intact until a switch succeeds and disposes this bar.
        when (action) {
            is KeyAction.ToolAction, KeyAction.ClipboardAction, KeyAction.CalculatorAction,
            KeyAction.StatusAreaAction, KeyAction.VoiceAction, KeyAction.LinkAction,
            KeyAction.LangSwitchShortAction, KeyAction.LangSwitchLongAction, KeyAction.LangSwitchAction,
            KeyAction.ShowInputMethodPickerAction, KeyAction.HandwritingAction,
            is KeyAction.PickerSwitchAction -> return false
            else -> Unit
        }
        val symbol = (action as? KeyAction.SymAction)?.sym?.sym
        val typed = when (action) {
            is KeyAction.CommitAction -> action.text
            is KeyAction.FcitxKeyAction -> action.act
            else -> null
        }?.singleOrNull()
        if (completion) {
            if (action is KeyAction.CapsAction) return false
            if (symbol == FcitxKeyMapping.FcitxKey_space || typed == ' ') {
                val completed = raw.ifEmpty { acceptedWord }
                precedingWord = if (completed.isEmpty()) "" else previousWord
                previousWord = completed
            } else if (typed?.isLetter() != true &&
                (symbol != FcitxKeyMapping.FcitxKey_BackSpace || raw.isEmpty())) {
                precedingWord = ""
                previousWord = ""
            }
            acceptedWord = ""
            raw = when {
                typed != null && typed.isLetter() && raw.length < 32 -> raw + typed
                symbol == FcitxKeyMapping.FcitxKey_BackSpace -> raw.dropLast(1)
                else -> ""
            }
            refresh()
            // Direct keyboards already insert the typed prefix. A choice appends only its suffix.
            return false
        }
        val input = typed?.lowercaseChar()
        val letter = input != null && when {
            korean -> input in 'ㄱ'..'ㅣ'
            strokes -> input in "hspnz"
            japanese -> input in 'a'..'z' || input == '\''
            else -> input in 'a'..'z'
        }
        if (letter) {
            if (mode == KeyboardMode.Wubi && raw.length == 4) {
                val first = choices.firstOrNull()
                if (first != null) finish(first) else if (table != null) clear() else return true
            }
            if (raw.length >= 128) {
                val first = choices.firstOrNull() ?: return true
                finish(first)
            }
            raw += requireNotNull(input)
            refresh()
            return true
        }
        if (raw.isEmpty()) return false
        when {
            symbol == FcitxKeyMapping.FcitxKey_BackSpace -> {
                raw = if (korean) EastAsianText.koreanBackspace(raw) else raw.dropLast(1)
                refresh()
            }
            symbol == FcitxKeyMapping.FcitxKey_space || symbol == FcitxKeyMapping.FcitxKey_Return ||
                action == KeyAction.SendAction -> choices.firstOrNull()?.let(::finish)
            action == KeyAction.ClearPreeditAction -> clear()
            action is KeyAction.CapsAction -> return false
            input != null || action is KeyAction.LayoutSwitchAction -> {
                val first = choices.firstOrNull() ?: return true
                finish(first)
                return false
            }
            else -> Unit
        }
        return true
    }

    companion object {
        private val loader = Executors.newSingleThreadExecutor()
        private val tables = mutableMapOf<KeyboardMode, CodeTable>()
    }
}
