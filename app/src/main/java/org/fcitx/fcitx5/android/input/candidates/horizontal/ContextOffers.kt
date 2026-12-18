// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import java.util.Calendar
import java.util.Locale
import java.text.SimpleDateFormat

internal object ContextOffers {
    private val times = mapOf("jintian" to "M月d日", "riqi" to "yyyy-MM-dd", "mingtian" to "M月d日",
        "shijian" to "HH:mm", "xingqi" to "EEEE")
    fun date(code: String, clock: () -> Calendar = { Calendar.getInstance() }): String? {
        val pattern = times[code] ?: return null
        val now = clock().clone() as Calendar
        if (code == "mingtian") now.add(Calendar.DATE, 1)
        return SimpleDateFormat(pattern, Locale.CHINA).apply { timeZone = now.timeZone }.format(now.time)
    }

    private val quantity = Regex("([0-9]{1,13}(?:[.][0-9]{1,2})?)(cm|km|kg|h|MiB)")
    fun convert(raw: String): String? {
        if (raw.firstOrNull()?.isDigit() != true) return null
        val match = quantity.matchEntire(raw) ?: return null
        val number = match.groupValues[1].toBigDecimal()
        val (value, unit) = when (match.groupValues[2]) {
            "cm" -> number.movePointLeft(2) to "m"
            "km" -> number.movePointRight(3) to "m"
            "kg" -> number.movePointRight(3) to "g"
            "h" -> number.multiply(60.toBigDecimal()) to "min"
            else -> number.divide(1024.toBigDecimal()) to "GiB"
        }
        return value.stripTrailingZeros().toPlainString() + " " + unit
    }

    private const val WORD = "[a-z]+(?:'[a-z]+)*"
    private val tail = Regex("(?:^|[\\s，。！？“(一-鿿])($WORD(?: +$WORD){0,2})$")
    private val questions = setOf("how are you", "are you sure", "is that okay", "what about you")
    private val spaces = Regex(" +")

    fun phrase(before: String): String? {
        // Never treat a truncated email, path or long token as a whole word.
        val text = before.takeLast(64).trimEnd(' ').lowercase().replace('’', '\'')
        val token = text.takeLastWhile { !it.isWhitespace() }
        if ('@' in token || "://" in token || '/' in token || '\\' in token) return null
        val match = tail.find(text) ?: return null
        if (before.length > 64 && match.groups[1]?.range?.first == 0) return null
        val words = spaces.replace(match.groupValues[1], " ")
        return if (words in questions) words else words.split(' ').takeLast(2).joinToString(" ")
    }

    // Preserve one trailing space as a boundary for punctuation, but never feed it to the lexicon.
    fun predictionContext(before: String): String? {
        if (before.lastOrNull()?.let { it.isWhitespace() && it != ' ' } == true) return null
        val words = phrase(before) ?: return null
        return if (before.endsWith(' ')) "$words " else words
    }

    private val punctuation = setOf("?", "!", ",")

    fun insertion(before: String?, offer: String): String? {
        val context = predictionContext(before ?: return null) ?: return null
        // Recheck the live context in case a space was just committed or the editor changed.
        if (offer in punctuation) return offer.takeIf { it in next(context, emptyList()) }
        if (!validWord(offer)) return null
        return if (context.endsWith(' ')) offer else " $offer"
    }

    private val validOffer = Regex("[A-Za-z]+(?:['’][A-Za-z]+)*")
    private fun validWord(word: String) = word.length in 1..32 && validOffer.matches(word)

    fun next(phrase: String, fallback: List<String>): List<String> {
        val separated = phrase.endsWith(' ')
        val normalized = phrase.trimEnd().lowercase().replace('’', '\'')
        val common = when (normalized) {
            "how are you" -> listOf("?", "today", "doing")
            "are you sure" -> listOf("?", "about", "that")
            "is that okay", "what about you" -> listOf("?", "now")
            "hello", "hi", "hey" -> listOf(",", "there", "!")
            "thanks" -> listOf("for", "!", "again")
            "how are" -> listOf("you", "things", "we")
            "don't worry" -> listOf("about", "I", "it")
            "can't wait" -> listOf("to", "for", "until")
            "i'm looking" -> listOf("forward", "for", "at")
            "i've been" -> listOf("working", "waiting", "trying")
            "let's meet" -> listOf("at", "tomorrow", "on")
            "follow up" -> listOf("on", "with", "tomorrow")
            "please find" -> listOf("attached", "the", "below")
            "i don't" -> listOf("know", "think", "want")
            "i can't" -> listOf("wait", "believe", "find")
            "i am", "i'm" -> listOf("going", "not", "sorry")
            "i want" -> listOf("to", "a", "you")
            "i would", "i'd" -> listOf("like", "love", "rather")
            "nice to" -> listOf("meet", "see", "hear")
            "let me" -> listOf("know", "see", "check")
            "could you" -> listOf("please", "help", "send")
            "would you" -> listOf("like", "please", "mind")
            "can you" -> listOf("help", "please", "send")
            "looking forward" -> listOf("to")
            "meet you" -> listOf("too", "there", "tomorrow")
            "you are", "you're" -> listOf("welcome", "right", "going")
            "we are", "we're" -> listOf("going", "ready", "still")
            "they are", "they're" -> listOf("going", "not", "still")
            "i have", "i've" -> listOf("a", "been", "to")
            "i will", "i'll" -> listOf("be", "let", "send")
            "see you" -> listOf("soon", "tomorrow", "later")
            "thank you" -> if (separated) listOf("for", "so", "very") else listOf("for", "!", "so")
            else -> when (normalized.substringAfterLast(' ')) {
                "i" -> listOf("am", "would", "have")
                "you" -> listOf("are", "can", "have")
                "it" -> listOf("is", "was", "will")
                "we", "they" -> listOf("are", "can", "have")
                "he", "she" -> listOf("is", "has", "was")
                "nice" -> listOf("to", "work")
                "let" -> listOf("me", "us")
                "let's" -> listOf("go", "see", "try")
                "don't" -> listOf("know", "think", "want")
                "please" -> listOf("let", "send", "check")
                "attached" -> listOf("is", "are", "file")
                "best" -> listOf("regards", "wishes", "way")
                "pull" -> listOf("request", "up")
                "source" -> listOf("code", "file")
                "new" -> listOf("York", "version", "project")
                "how" -> listOf("are", "do", "can")
                "could" -> listOf("you", "we", "I")
                "see" -> listOf("you", "the", "if")
                "thank" -> listOf("you")
                "looking" -> listOf("forward", "for")
                "would" -> listOf("like", "you")
                else -> emptyList()
            }
        }
        // Only curated phrases can offer punctuation. Dictionary entries remain words only.
        return (common.asSequence().filterNot { separated && it in punctuation } +
            fallback.asSequence().filter(::validWord))
            .distinctBy { it.lowercase() }.take(3).toList()
    }
}
