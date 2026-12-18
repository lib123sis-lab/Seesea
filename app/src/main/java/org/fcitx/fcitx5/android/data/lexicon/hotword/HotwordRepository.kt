/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.data.lexicon.hotword

import timber.log.Timber
import java.io.File

internal sealed class HotwordPackState {
    data object Ready : HotwordPackState()
    data class Broken(val problem: HotwordPackProblem) : HotwordPackState()
}

internal data class HotwordPack(
    val id: String,
    val dir: File,
    val state: HotwordPackState,
    val manifest: HotwordPackManifest?,
    val installedAtMs: Long,
) {
    val isReady: Boolean get() = state is HotwordPackState.Ready
}

/**
 * Reads hotword packs from [root] and merges them with the builtin fallback table.
 *
 * Load order is "user pack first, builtin second": a valid user pack wins for words it contains,
 * everything else falls through to the builtin table. That is the "用户包 > 内置回退" contract –
 * not a word level union with a numeric priority, because both tables are small and the builtin
 * table is only there to keep the keyboard useful when no pack is installed.
 *
 * The class is pure Kotlin (no Android imports) so it can be unit tested with a temporary
 * directory; [HotwordBuiltin] wires it to `assets/hotword/merged.tsv` on device.
 */
internal class HotwordRepository(
    private val root: File,
    private val builtin: () -> List<Hotword> = { emptyList() },
) {

    @Volatile private var snapshot: Snapshot? = null
    private class Snapshot(val userWords: List<Hotword>, val builtinWords: List<Hotword>) {
        val exactWords = (userWords + builtinWords).groupBy(Hotword::pinyin)
        val appNames = (userWords.asSequence() + builtinWords.asSequence())
            .filter { it.category == HotwordCategory.APP && it.weight >= 1.3f }
            .mapTo(hashSetOf()) { it.word }
    }

    /** All directories that look like a pack, valid or broken. Never null. */
    fun packs(): List<HotwordPack> {
        val dirs = root.listFiles().orEmpty()
            .filter { it.isDirectory }
            .filterNot { it.name.startsWith(".") || it.name.endsWith(".old") }
            .filter { HotwordPackFormats.ID_PATTERN.matches(it.name) }
            .sortedBy { it.name }
        return dirs.map { describe(it) }
    }

    /** The pack the keyboard actually loads: newest version among the ready ones. */
    fun activePack(): HotwordPack? = packs()
        .filter { it.isReady }
        .maxWithOrNull(Comparator { a, b ->
            val byVersion = compareVersions(versionKey(a.manifest), versionKey(b.manifest))
            if (byVersion != 0) byVersion else a.id.compareTo(b.id)
        })

    fun install(zip: File, expectedId: String? = null): HotwordPackInstallResult {
        val result = HotwordPackInstaller.install(root, zip, expectedId)
        if (result is HotwordPackInstallResult.Installed) reload()
        return result
    }

    fun uninstall(id: String): Boolean {
        if (!HotwordPackFormats.ID_PATTERN.matches(id)) return false
        val packDir = File(root, id)
        val oldDir = File(root, id + ".old")
        val receipt = File(root, id + HotwordPackFormats.RECEIPT_SUFFIX)
        if (!packDir.exists() && !oldDir.exists() && !receipt.exists()) return false
        var removed = false
        if (packDir.exists() && packDir.deleteRecursively()) removed = true
        if (oldDir.exists() && oldDir.deleteRecursively()) removed = true
        if (receipt.exists() && receipt.delete()) removed = true
        if (removed) reload()
        return removed
    }

    /** All known words: the active user pack first, then the builtin fallback (deduped by word). */
    fun entries(): List<Hotword> {
        val snapshot = requireSnapshot()
        val seen = HashSet<String>(snapshot.userWords.size + snapshot.builtinWords.size)
        val result = ArrayList<Hotword>(snapshot.userWords.size + snapshot.builtinWords.size)
        for (hotword in snapshot.userWords + snapshot.builtinWords) {
            if (seen.add(hotword.word)) result += hotword
        }
        return result
    }

    /**
     * @param pinyin lowercase pinyin prefix without spaces (`xingba`)
     * @return up to [limit] entries, best weight first, user pack before builtin
     */
    fun lookup(pinyin: String, limit: Int = Int.MAX_VALUE): List<Hotword> {
        if (limit <= 0) return emptyList()
        val key = pinyin.trim().lowercase()
        if (key.isEmpty() || key.any { it !in 'a'..'z' }) return emptyList()
        val snapshot = requireSnapshot()
        val result = ArrayList<Hotword>(minOf(limit, 32))
        val seen = HashSet<String>(minOf(limit, 32) * 2)
        appendMatches(snapshot.userWords, key, limit, result, seen)
        appendMatches(snapshot.builtinWords, key, limit, result, seen)
        return result
    }

    /** Full pinyin lookup for composition. The prefix catalog retains [lookup]. */
    fun lookupExact(pinyin: String, limit: Int): List<Hotword> {
        if (limit <= 0) return emptyList()
        val key = pinyin.trim().lowercase()
        return requireSnapshot().exactWords[key].orEmpty().asSequence()
            .distinctBy(Hotword::word)
            .take(limit)
            .toList()
    }

    // Never trigger a pack scan from a strip refresh.
    fun prominentApps(): Set<String> = snapshot?.appNames.orEmpty()

    fun prewarm() {
        requireSnapshot()
    }

    fun reload() {
        snapshot = null
    }

    private fun requireSnapshot(): Snapshot {
        snapshot?.let { return it }
        val active = activePack()
        val userWords = if (active == null) emptyList() else HotwordPackVerifier.readWords(
            File(active.dir, HotwordPackFormats.WORDS_FILE)
        ).orEmpty().sortedWith(RANKING)
        val builtinWords = runCatching { builtin() }.onFailure {
            Timber.w(it, "Builtin hotword table is unreadable")
        }.getOrDefault(emptyList()).sortedWith(RANKING)
        return Snapshot(userWords, builtinWords).also { snapshot = it }
    }

    private fun appendMatches(
        source: List<Hotword>,
        key: String,
        limit: Int,
        into: ArrayList<Hotword>,
        seen: HashSet<String>,
    ) {
        for (hotword in source) {
            if (into.size >= limit) return
            if (!hotword.pinyin.startsWith(key)) continue
            if (!seen.add(hotword.word)) continue
            into += hotword
        }
    }

    private fun describe(dir: File): HotwordPack {
        val id = dir.name
        val manifestFile = File(dir, HotwordPackFormats.MANIFEST_FILE)
        val manifest = runCatching {
            manifestFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)
        }.getOrNull()?.let { HotwordPackManifest.parse(it, expectedId = id) }
        val parsed = (manifest as? HotwordPackManifestResult.Parsed)?.manifest
        val state = when {
            manifest == null -> HotwordPackState.Broken(HotwordPackProblem.MISSING_MANIFEST)
            parsed == null -> HotwordPackState.Broken(HotwordPackProblem.BAD_MANIFEST)
            else -> HotwordPackVerifier.verify(dir, parsed).let { problem ->
                if (problem == null) HotwordPackState.Ready else HotwordPackState.Broken(problem)
            }
        }
        return HotwordPack(
            id = id,
            dir = dir,
            state = state,
            manifest = parsed,
            installedAtMs = readInstalledAt(dir),
        )
    }

    private fun readInstalledAt(dir: File): Long {
        val meta = File(dir.parentFile, dir.name + HotwordPackFormats.RECEIPT_SUFFIX)
        if (!meta.isFile) return 0L
        return runCatching {
            meta.readLines(Charsets.UTF_8)
                .firstOrNull { it.startsWith("installedAt=") }
                ?.substringAfter('=')
                ?.toLongOrNull()
        }.getOrNull() ?: 0L
    }

    private companion object {

        /** Weight first, then the shorter pinyin, then the word – deterministic across JVMs. */
        val RANKING: Comparator<Hotword> =
            compareByDescending<Hotword> { it.weight }
                .thenBy { it.pinyin.length }
                .thenBy { it.word }

        /** "1.10.0" > "1.9.0": compare numeric segments, missing segments count as 0. */
        fun versionKey(manifest: HotwordPackManifest?): List<Int> {
            if (manifest == null) return emptyList()
            return manifest.version.split('.').map { part ->
                part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
            }
        }

        fun compareVersions(a: List<Int>, b: List<Int>): Int {
            val size = maxOf(a.size, b.size)
            for (index in 0 until size) {
                val left = a.getOrElse(index) { 0 }
                val right = b.getOrElse(index) { 0 }
                if (left != right) return left.compareTo(right)
            }
            return 0
        }
    }
}
