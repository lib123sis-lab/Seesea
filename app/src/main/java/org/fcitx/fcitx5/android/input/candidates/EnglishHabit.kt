package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import org.fcitx.fcitx5.android.data.prefs.TypingPreferences
import android.text.InputType

/**
 * m02387 A: purely local English sentence habits.
 *
 * - capitalize the first letter when the caret sits at the start of a sentence
 *   (editor asks for it via [CAP_SENTENCES], i.e. `InputType.TYPE_TEXT_FLAG_CAP_SENTENCES`);
 * - append one space after `. , ! ? ; :` when the commit ends with a sentence punctuation,
 *   without doubling existing spaces and without touching decimals/URL-ish fragments.
 *
 * The switch is Android-local and defaults to on (Gboard-style); raw per-key English typing still
 * belongs to the input service, which can call [apply] from its commit hook.
 */
internal object EnglishHabit {

    /** Same bit value as `android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES`. */
    const val CAP_SENTENCES = 1 shl 14

    fun enabled(context: Context): Boolean =
        prefs(context).getBoolean(TypingPreferences.ENGLISH_SENTENCE_HABITS, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(TypingPreferences.ENGLISH_SENTENCE_HABITS, enabled).apply()
    }

    /** Apply sentence habits only in ordinary text fields that permit suggestions. */
    fun permitted(enabled: Boolean, englishKeyboard: Boolean, inputType: Int?): Boolean {
        if (!enabled || !englishKeyboard || inputType == null ||
            inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT ||
            inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
        ) return false
        return when (inputType and InputType.TYPE_MASK_VARIATION) {
            InputType.TYPE_TEXT_VARIATION_NORMAL,
            InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE,
            InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE,
            InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT -> true
            else -> false
        }
    }

    /** Read editor context only after the gate passes; a missing or failing read leaves text alone. */
    fun applyIfPermitted(
        text: String, inputType: Int?, englishKeyboard: Boolean, enabled: Boolean,
        cursorBefore: () -> CharSequence?,
    ): String {
        if (!permitted(enabled, englishKeyboard, inputType)) return text
        val before = runCatching(cursorBefore).getOrNull() ?: return text
        return apply(text, before, requireNotNull(inputType))
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(TypingPreferences.STORE, Context.MODE_PRIVATE)

    /**
     * Returns [text] with the sentence-start capital and/or the trailing space applied.
     * [cursorBefore] is the text directly before the caret (may be blank); [inputType] is the
     * editor's input type, only [CAP_SENTENCES] is inspected.
     */
    fun apply(text: String, cursorBefore: CharSequence, inputType: Int): String {
        if (text.isEmpty()) return text
        var result = text
        val before = cursorBefore.takeLast(64).toString()
        val token = before.takeLastWhile { !it.isWhitespace() }
        // Punctuation frequently arrives in a separate editor transaction.
        if (text.length == 1 && text[0] in ".,:" && token.lastOrNull()?.isDigit() == true) return text
        if (text == ":" && token.lowercase() in protocols) return text
        if (text == "." && token.length == 1 && token.first().isLetter()) return text
        val fragment = token + text.takeWhile { !it.isWhitespace() }
        if (fragment.contains("://") || '@' in fragment || fragment.startsWith("www.", true) ||
            isPath(fragment) || fragment.startsWith('#') || fragment.contains('_') ||
            fragment.contains('\\') || fragment.contains('`')) return text
        // The host can commit a whole address, time, or version number in a single event.
        if (text.last() in ".,:" && text.getOrNull(text.lastIndex - 1)?.isDigit() == true) return text
        // A quote or bracket before a product name must not turn iPhone into IPhone.
        val firstWord = text.dropWhile { it in OPENERS }.takeWhile { it.isLetter() }
        val abbreviation = fragment.length <= 32 && initials.matches(fragment)
        if (!abbreviation && '.' in fragment && address.containsMatchIn(fragment.take(256))) return text
        if (inputType and CAP_SENTENCES != 0 && startsSentence(before) && !abbreviation &&
            !(firstWord.firstOrNull()?.isLowerCase() == true && firstWord.any { it.isUpperCase() })) {
            result = capitalizeFirstLetter(result)
        }
        return appendSpaceAfterPunctuation(result)
    }

    // A single slash is also common in prose ("and/or"). Require a path prefix,
    // directory separator at the end, or multiple components before bypassing habits.
    private fun isPath(fragment: String): Boolean {
        val slash = fragment.indexOf('/')
        return slash >= 0 && (slash == 0 || slash == fragment.lastIndex ||
            fragment.startsWith("./") || fragment.startsWith("../") || fragment.startsWith("~/") ||
            fragment.indexOf('/', slash + 1) >= 0)
    }

    private fun startsSentence(cursorBefore: CharSequence): Boolean {
        var index = cursorBefore.length - 1
        while (index >= 0 && (cursorBefore[index] == ' ' || cursorBefore[index] == '\t')) index--
        if (index >= 0 && (cursorBefore[index] == '\n' || cursorBefore[index] == '\r')) return true
        if (index < 0) return true
        // Allow closing quotes/brackets after the punctuation: `He said "hi."|`
        while (index >= 0 && cursorBefore[index] in CLOSERS) index--
        if (index < 0) return true
        if (cursorBefore[index] == '.') {
            val last = cursorBefore.subSequence(0,index+1).toString().takeLastWhile { !it.isWhitespace() }
            val abbreviation = last.dropWhile { it in OPENERS }
            if (abbreviation.lowercase() in nonTerminal || initials.matches(abbreviation) ||
                (last.length == 2 && last.first().isLetter() && index == cursorBefore.lastIndex) ||
                last.dropLast(1).lastOrNull()?.isDigit() == true &&
                index == cursorBefore.lastIndex) return false
        }
        return cursorBefore[index] in SENTENCE_END
    }

    private fun capitalizeFirstLetter(text: String): String {
        val index = text.indexOfFirst { it.isLetter() }
        if (index < 0) return text
        val original = text[index]
        val upper = original.uppercaseChar()
        if (upper == original) return text
        return buildString(text.length) {
            append(text, 0, index)
            append(upper)
            append(text, index + 1, text.length)
        }
    }

    private fun appendSpaceAfterPunctuation(text: String): String {
        if (text.isEmpty() || text.last().isWhitespace()) return text
        var index = text.length - 1
        while (index >= 0 && text[index] in CLOSERS) index--
        if (index < 0) return text
        if (text[index] !in PUNCTUATION) return text
        // "3." stays a decimal (or an ordinal fragment), never "3. " mid-number.
        if (text[index] == '.' && index > 0 && text[index - 1].isDigit()) return text
        // Do not pad URL-ish fragments such as "https://" or "example.com/path".
        if (text.contains("://")) return text
        return text + " "
    }

    private val initials = Regex("""(?:[a-zA-Z]\.){2,}""")
    private val address = Regex("""[a-zA-Z0-9-]+\.[a-zA-Z]{2,}(?:[./:?]|$)""")
    private val protocols = setOf("http","https","ftp","mailto","file","ssh","tel")
    private val nonTerminal = setOf("e.g.","i.e.","mr.","mrs.","ms.","dr.","prof.","vs.","etc.","no.","fig.","jr.","sr.","st.","dept.","approx.","p.m.","a.m.")
    private val SENTENCE_END = charArrayOf('.', '!', '?', '\n', '。', '！', '？')
    private val PUNCTUATION = charArrayOf('.', ',', '!', '?', ';', ':')
    private const val OPENERS = "\"'([{“‘"
    private val CLOSERS = charArrayOf('"', '\'', ')', ']', '}', '”', '’')
}
