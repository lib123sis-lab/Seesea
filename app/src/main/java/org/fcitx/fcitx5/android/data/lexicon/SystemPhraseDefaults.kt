// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

/**
 * Adds system default custom phrases that a user file does not define yet.
 *
 * The v043 migration retired the 0.4.2 everyday phrase block and kept only `kbky`.
 * Later releases that ship a new system default (for example the emoji abbreviations
 * `xs` and `xk`, symbol names the nine-key layout cannot spell, or the initials
 * `jxs`/`zsy`) must reach devices that already own a customphrase file, otherwise
 * the user copy shadows the asset shipped inside the APK.
 *
 * Only keys the user does not occupy are added, and the marker comment keeps the
 * block idempotent. User-owned keys and disabled (negative order) phrases are never
 * rewritten.
 */
internal object SystemPhraseDefaults {

    const val VERSION = "v048"

    const val BEGIN = "# fcitx-system-defaults v048 begin\n"
    const val END = "# fcitx-system-defaults v048 end\n"

    data class Phrase(val key: String, val value: String, val order: Int = 1)

    /*
     * `xs` is the smiley people type as the very first thing after a keyboard install.
     * The native addon places a custom phrase at the 1-based position named by its order
     * (`im/pinyin/pinyin.cpp`: `CustomPhraseCandidateWord(..., result.order() - 1, ...)` is
     * inserted at that index), so order 2 keeps a normal pinyin word first and puts 🤣 on
     * the second slot instead of swallowing the first one.
     */
    val EmojiAbbreviations: List<Phrase> = listOf(
        Phrase("xs", "\uD83E\uDD23", 2),
        Phrase("xk", "\uD83D\uDE02", 2)
    )

    /*
     * `jiahao` used to produce 加号 only as a word; the symbol candidate of the native
     * addon is not reachable from the nine-key layout. Order 2 keeps the Chinese word
     * ahead of the symbol while still offering it in the candidate bar.
     */
    val SymbolAbbreviations: List<Phrase> = listOf(
        Phrase("jiahao", "\u2795", 2),
        Phrase("jianhao", "\u2796", 2),
        Phrase("chenghao", "\u2716", 2),
        Phrase("chuhao", "\u2797", 2),
        Phrase("baifenhao", "\uFF05", 2),
        Phrase("denghao", "\uFF1D", 2)
    )

    /*
     * Initials that the statistical model ranks low after the 0.6.0 lexicon merge.
     * A phrase default restores the first-candidate expectation without touching the model.
     */
    val CommonAbbreviations: List<Phrase> = listOf(
        Phrase("jxs", "继续说"),
        Phrase("zsy", "这样啊"),
        // Everyday net abbreviations: the initials alone are what people actually type.
        Phrase("yyds", "永远的神"),
        Phrase("xswl", "笑死我了"),
        Phrase("awsl", "啊我死了"),
        Phrase("nsdd", "你说得对"),
        Phrase("zqsg", "真情实感"),
        Phrase("xdm", "兄弟们"),
        Phrase("jrm", "家人们"),
        Phrase("pyq", "朋友圈"),
        Phrase("yygq", "阴阳怪气"),
        Phrase("dddd", "懂的都懂"),
        Phrase("tql", "太强了"),
        Phrase("dbq", "对不起"),
        Phrase("xjj", "小姐姐"),
        Phrase("srds", "虽然但是"),
        Phrase("drl", "打扰了"),
        Phrase("hxd", "好兄弟")
    )

    val All: List<Phrase> = EmojiAbbreviations + SymbolAbbreviations + CommonAbbreviations

    /*
     * `kbky` predates this object: the v043 migration guarantees it in the engine file, so the
     * editor must treat it as builtin too. It is deliberately not part of [All] so injection
     * stays limited to the abbreviations reviewed for this release.
     */
    val Inherited: List<Phrase> = listOf(Phrase("kbky", "可不可以"))

    /** Every row the editor must hide and preserve: injected defaults plus inherited rows. */
    val Builtin: List<Phrase> = All + Inherited

    /*
     * Signatures injected by earlier releases that must move to a new order. A user edit of the
     * same key/value keeps its own order, so the retune matches the exact retired triple.
     */
    val Retired: List<Phrase> = listOf(
        Phrase("xs", "\uD83E\uDD23", 1),
        Phrase("xk", "\uD83D\uDE02", 1)
    )

    /**
     * Moves a phrase that a former release injected with an outdated order to the order the
     * current defaults ask for. Only exact retired (key, value, order) triples are touched:
     * lines the user edited, and every other key, are returned byte-identical.
     */
    fun retune(existing: String, retired: List<Phrase>, defaults: List<Phrase>): String {
        if (existing.isEmpty() || retired.isEmpty()) return existing
        val current = defaults.associateBy { it.key to it.value }
        var changed = false
        val result = buildString {
            for (raw in existing.lineSequence()) {
                val line = raw.trim()
                val phrase = parseLine(line)
                val replacement = if (phrase != null && retired.contains(phrase)) {
                    current[phrase.key to phrase.value]
                } else {
                    null
                }
                val order = phrase?.order
                if (replacement != null && order != null && replacement.order != order) {
                    changed = true
                    append(replacement.key).append(',').append(replacement.order).append('=').append(replacement.value).append('\n')
                } else {
                    append(raw).append('\n')
                }
            }
        }
        if (!changed) return existing
        return result.removeSuffix("\n").let { if (existing.endsWith("\n")) it + "\n" else it }
    }

    private fun parseLine(line: String): Phrase? {
        if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) return null
        val comma = line.indexOf(',')
        if (comma <= 0) return null
        val equals = line.indexOf('=', comma + 1)
        if (equals <= comma) return null
        val order = line.substring(comma + 1, equals).trim().toIntOrNull() ?: return null
        val key = line.substring(0, comma).trim()
        val value = line.substring(equals + 1)
        if (key.isEmpty() || value.isEmpty()) return null
        return Phrase(key, value, order)
    }

    fun inject(existing: String, defaults: List<Phrase>): String {
        val occupied = keys(existing)
        val missing = defaults.filter { occupied.add(it.key) }
        if (missing.isEmpty()) return existing
        val body = buildString {
            append(BEGIN)
            for (phrase in missing) append(phrase.key).append(',').append(phrase.order).append('=').append(phrase.value).append('\n')
            append(END)
        }
        val base = when {
            existing.isEmpty() -> ""
            existing.endsWith("\n") -> existing
            else -> existing + "\n"
        }
        return base + body
    }

    fun injectedKeys(existing: String, defaults: List<Phrase>): List<String> {
        val occupied = keys(existing)
        return defaults.filter { occupied.add(it.key) }.map { it.key }
    }

    private fun keys(text: String): MutableSet<String> {
        val result = HashSet<String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
            val comma = line.indexOf(',')
            if (comma > 0) result.add(line.substring(0, comma).trim())
        }
        return result
    }
}
