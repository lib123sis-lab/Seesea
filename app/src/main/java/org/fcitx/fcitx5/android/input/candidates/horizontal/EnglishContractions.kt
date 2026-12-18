// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

internal object EnglishContractions {
    private val endings = mapOf(
        "i" to listOf("m", "ll", "ve", "d"),
        "you" to listOf("re", "ll", "ve", "d"),
        "we" to listOf("re", "ll", "ve", "d"),
        "they" to listOf("re", "ll", "ve", "d"),
        "he" to listOf("s", "ll", "d"),
        "she" to listOf("s", "ll", "d"),
        "it" to listOf("s", "ll", "d")
    )

    private val aliases = listOf("don't","can't","won't","isn't","aren't","didn't","doesn't",
        "couldn't","shouldn't","wouldn't","wasn't","weren't","haven't","hasn't","hadn't",
        "that's","what's","let's","there's","here's","how's","where's","who's",
        "could've", "would've", "should've", "might've", "must've", "needn't", "mightn't",
        "who've", "what've", "shouldn't've", "wouldn't've", "couldn't've", "what'll", "who'll", "that'll", "there'll", "when's", "why's", "y'all", "who'd", "where'd", "when'd", "how'd",
        "that'd", "there'd", "what'd", "it'd've", "i'd've", "we'd've", "you'd've", "they'd've")
        .associateBy { it.replace("'", "") }
    // Only reviewed misspellings and reversible spelling variants. These offers use
    // the same editor ticket as contractions and never replace the literal by default.
    private val spelling = buildMap {
        putAll(mapOf(
            "teh" to "the", "adn" to "and", "taht" to "that", "thsi" to "this",
            "hellp" to "hello", "helol" to "hello", "helllo" to "hello", "helo" to "hello",
            "wrold" to "world", "freind" to "friend", "recieve" to "receive", "recieved" to "received",
            "becuase" to "because", "becaus" to "because", "abotu" to "about", "adress" to "address",
            "definately" to "definitely", "seperate" to "separate", "mesage" to "message",
            "tomorow" to "tomorrow", "thabks" to "thanks", "thanls" to "thanks", "pleasr" to "please",
            "pleaase" to "please", "aplication" to "application", "wierd" to "weird"
        ))
        for ((us, uk) in listOf(
            "color" to "colour", "favor" to "favour", "center" to "centre",
            "behavior" to "behaviour", "analyze" to "analyse", "organize" to "organise",
            "favorite" to "favourite", "theater" to "theatre", "traveling" to "travelling"
        )) {
            put(us, uk)
            put(uk, us)
        }
    }

    fun offers(raw: String): List<String> {
        if (raw.length !in 1..14) return emptyList()
        // Keep the literal as typed. Normalize only for matching and avoiding duplicate offers.
        val normalized = raw.replace('’', '\'')
        val key = normalized.lowercase()
        org.fcitx.fcitx5.android.input.candidates.EnglishNames.canonical(raw)?.let { return if (it == raw) emptyList() else listOf(it) }
        (aliases[key] ?: aliases[key.replace("'", "")]?.takeIf { candidate ->
            "'" in key && candidate.startsWith(key.substringBeforeLast("'") + "'") &&
                key.count { it == '\'' } == 1
        } ?: spelling[key]?.takeIf {
            raw.all(Char::isUpperCase) || raw.drop(1).all(Char::isLowerCase)
        })?.let {
            return listOf(when {
                raw.all(Char::isUpperCase) -> it.uppercase()
                raw.first().isUpperCase() -> it.replaceFirstChar(Char::uppercaseChar)
                else -> it
            }).filterNot { it == normalized }
        }
        val base = if (key.startsWith("it")) "it" else endings.keys.firstOrNull { key.startsWith(it) } ?: return emptyList()
        val tail = key.drop(base.length).removePrefix("'")
        val label = if (base == "i") "I" else raw.take(base.length)
        val caps = label.length > 1 && label.all(Char::isUpperCase)
        return endings.getValue(base).filter { it.startsWith(tail) }
            .map { label + "'" + if (caps) it.uppercase() else it }
            .filterNot { it.equals(normalized, true) }
    }
}
