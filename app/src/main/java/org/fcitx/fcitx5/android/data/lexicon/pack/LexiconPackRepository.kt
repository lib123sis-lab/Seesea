// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon.pack

import java.io.File

/**
 * Read-only view of `files/lexicon/packs/`.
 *
 * Layout: `<root>/<packId>/<version>/manifest.json` + `words.tsv`. Several versions of the
 * same pack may coexist; [activePacks] keeps the highest version that the running app supports.
 * External entries are merged ahead of the built-in `t9-*` tables without rebuilding them.
 *
 * This class intentionally does not touch LibreRime or the assets directory; callers feed the
 * resulting sequence into the nine-key lexicon / 26-key supplementary word path.
 */
class LexiconPackRepository(
    private val root: File,
    private val appVersionCode: Int
) {
    /** Every readable and schema-valid pack, including versions the app is too old for. */
    fun installedPacks(): List<LexiconPack> {
        if (!root.isDirectory) return emptyList()
        val packs = ArrayList<LexiconPack>()
        root.listFiles()?.filter { it.isDirectory }?.forEach { idDir ->
            val id = idDir.name
            if (!LexiconPack.ID_PATTERN.matches(id)) return@forEach
            idDir.listFiles()?.forEach { versionDir ->
                if (!versionDir.isDirectory) return@forEach
                readPack(id, versionDir)?.let(packs::add)
            }
            // Tolerate a flat `<root>/<id>/manifest.json` layout as well; version comes from the manifest.
            if (File(idDir, LexiconPack.MANIFEST_FILE).isFile) {
                readPack(id, idDir)?.let(packs::add)
            }
        }
        return packs.sortedWith(compareBy({ it.id }, { it.manifest.version }))
    }

    /** Highest supported version per pack id, sorted by id; feed this to [entries]/[mergedEntries]. */
    fun activePacks(): List<LexiconPack> =
        installedPacks()
            .filter { it.manifest.minAppVersion <= appVersionCode }
            .groupBy { it.id }
            .map { (_, versions) -> versions.maxByOrNull { it.manifest.version }!! }
            .sortedBy { it.id }

    /** Lazily stream valid word rows; malformed rows are skipped so one bad line cannot brick the pack. */
    fun entries(packs: List<LexiconPack> = activePacks()): Sequence<LexiconEntry> = sequence {
        for (pack in packs) {
            if (!pack.wordsFile.isFile) continue
            val reader = pack.wordsFile.bufferedReader(Charsets.UTF_8)
            try {
                while (true) {
                    val line = reader.readLine() ?: break
                    val entry = parseEntry(line) ?: continue
                    yield(entry)
                }
            } finally {
                reader.close()
            }
        }
    }

    /**
     * External packs first, then [builtin]; the first occurrence of a word wins, so a pack that
     * pins a word keeps its frequency/order over the built-in tables.
     */
    fun mergedEntries(
        builtin: Sequence<LexiconEntry>,
        packs: List<LexiconPack> = activePacks()
    ): Sequence<LexiconEntry> = sequence {
        val seen = HashSet<String>()
        for (entry in entries(packs)) {
            if (seen.add(entry.word)) yield(entry)
        }
        for (entry in builtin) {
            if (seen.add(entry.word)) yield(entry)
        }
    }

    private fun readPack(id: String, dir: File): LexiconPack? {
        val manifestFile = File(dir, LexiconPack.MANIFEST_FILE)
        if (!manifestFile.isFile) return null
        val manifest = runCatching { LexiconPackManifest.read(manifestFile) }.getOrNull() ?: return null
        if (!File(dir, LexiconPack.WORDS_FILE).isFile) return null
        return LexiconPack(id, dir, manifest)
    }

    private fun parseEntry(line: String): LexiconEntry? {
        val trimmed = line.trimEnd('\r')
        if (trimmed.isEmpty() || trimmed.startsWith("#")) return null
        val columns = trimmed.split('\t')
        if (columns.size < 3) return null
        val word = columns[0]
        if (word.isEmpty() || word.any { it.isWhitespace() }) return null
        val pinyin = columns[1]
        if (pinyin.isEmpty() || pinyin.any { it !in 'a'..'z' && it != '\'' }) return null
        val frequency = columns[2].toIntOrNull() ?: return null
        if (frequency <= 0) return null
        return LexiconEntry(word, pinyin, frequency)
    }
}
