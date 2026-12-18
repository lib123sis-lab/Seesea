// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon.pack

import java.io.File

/** One word row of an external pack; mirrors the columns of the built-in t9 tables. */
data class LexiconEntry(val word: String, val pinyin: String, val frequency: Int)

/**
 * An installed pack directory: `<root>/<id>/<version>/` with `manifest.json` and `words.tsv`.
 */
data class LexiconPack(
    val id: String,
    val directory: File,
    val manifest: LexiconPackManifest
) {
    val wordsFile: File get() = File(directory, WORDS_FILE)

    companion object {
        const val MANIFEST_FILE = "manifest.json"
        const val WORDS_FILE = "words.tsv"
        val ID_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
    }
}
