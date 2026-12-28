// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import java.io.File

/** Fcitx text settings. Never import a profile, executable, dictionary path, plugin or cloud option. */
internal object NativePreferenceFiles {
    val addons = setOf("pinyin.conf", "punctuation.conf", "chttrans.conf", "table.conf")
    val maps = setOf("punc.mb.zh_CN", "punc.mb.zh_TW", "punc.mb.zh_HK")
    private const val MAX_BYTES = 1024 * 1024
    private val bool = setOf("True", "False")
    private val fields = mapOf(
        "config" to mapOf(
            "Behavior" to setOf("ActiveByDefault", "PreeditEnabledByDefault", "ShowInputMethodInformation",
                "CompactInputMethodInformation", "ShowFirstInputMethodInformation", "PreloadInputMethod"),
            "Hotkey" to setOf("EnumerateWithTriggerKeys", "EnumerateSkipFirst")
        ),
        "pinyin.conf" to mapOf(
            "" to setOf("Prediction", "SpellEnabled", "SymbolsEnabled", "ExtBEnabled", "ChaiziEnabled",
                "StrokeCandidateEnabled", "UseKeypadAsSelection", "ShowShuangpinMode", "BackSpaceToUnselect",
                "PreeditCursorPositionAtBeginning", "PinyinInPreedit", "VAsQuickphrase")
        ),
        "punctuation.conf" to mapOf("" to setOf("Enabled", "HalfWidthPuncAfterLetterOrNumber",
            "TypePairedPunctuationsTogether")),
        "table.conf" to mapOf("" to setOf("Prediction", "KeypadAsInput", "CommitWhenDeactivate",
            "PreeditCursorPositionAtBeginning", "FirstCandidateAsPreedit", "UseContextRelatedOrder"))
    )
    private val hotkeys = setOf("TriggerKeys", "AltTriggerKeys", "ActivateKeys", "DeactivateKeys",
        "EnumerateForwardKeys", "EnumerateBackwardKeys", "PrevPage", "NextPage", "PrevCandidate",
        "NextCandidate", "TogglePreedit")
    private val shortcut = Regex("""(?:(?:Control|Alt|Shift|Super)\+){0,4}[A-Za-z0-9_]{1,32}""")
    private fun accepts(file: String, section: String, key: String, value: String): Boolean {
        if (key in fields[file]?.get(section).orEmpty()) return value in bool
        if (file == "config" && section == "Behavior" && key == "DefaultPageSize")
            return (value.toIntOrNull() ?: -1) in 1..10
        if (section.isEmpty() && file in setOf("pinyin.conf", "table.conf")) {
            if (key == "PredictionSize" || key == "PageSize") return (value.toIntOrNull() ?: -1) in 1..10
            if (key == "CandidateLayoutHint") return value in setOf("Horizontal", "Vertical", "NotSet")
        }
        if (section.isEmpty() && file == "chttrans.conf") return when (key) {
            "Engine" -> value in setOf("Native", "OpenCC")
            "OpenCCS2TProfile" -> value in setOf("s2t.json", "s2tw.json", "s2twp.json", "s2hk.json")
            "OpenCCT2SProfile" -> value in setOf("t2s.json", "tw2s.json", "tw2sp.json", "hk2s.json")
            else -> false
        }
        if ((key.toIntOrNull() ?: -1) !in 0..31) return false
        if (file == "chttrans.conf" && section == "EnabledIM")
            return value in setOf("pinyin", "shuangpin", "wubi", "wubi86", "stroke")
        val isShortcut = if (file == "config") section.startsWith("Hotkey/") &&
            section.substringAfter('/') in hotkeys else file in addons && section == "Hotkey"
        return isShortcut && shortcut.matches(value)
    }

    private val spaces = Regex("[ \\t]+")
    private fun mappings(text: String, symbols: Boolean): String? {
        if (text.isEmpty()) return ""
        val rows = text.lineSequence().filter { it.isNotBlank() }.map { row ->
            val parts = row.trim().split(spaces, limit = 4)
            if (parts.size !in 2..(if (symbols) 2 else 3) || parts.any { s ->
                s.length !in 1..64 || s.any { it.isWhitespace() || it.isISOControl() }
            } || !symbols && parts.first().codePointCount(0, parts.first().length) != 1) return@map null
            parts.joinToString(" ")
        }.filterNotNull().toList()
        return rows.takeIf { it.isNotEmpty() }?.joinToString("\n", postfix = "\n")
    }

    /** Merge only accepted fields. In particular, [Fuzzy] and ShuangpinProfile belong to the keyboard. */
    internal fun filtered(file: String, raw: String, local: String = ""): String? {
        if (file in maps || file == "symbols") return mappings(raw, file == "symbols")
        if (file !in fields && file != "chttrans.conf") return null
        val edits = linkedMapOf<Pair<String, String>, String>()
        val repeated = hashSetOf<Pair<String, String>>()
        var section = ""
        fun field(line: String): Pair<String, String>? {
            val item = line.trim()
            if (item.startsWith('[')) {
                section = item.removeSurrounding("[", "]")
                return null
            }
            if ('=' !in item || item.startsWith('#')) return null
            return section to item.substringBefore('=').trim()
        }
        for (line in raw.lineSequence()) {
            val id = field(line) ?: continue
            val value = line.substringAfter('=').trim()
            if (!accepts(file, section, id.second, value)) continue
            if (edits.put(id, value) != null) repeated.add(id)
        }
        edits.keys.removeAll(repeated)
        if (edits.isEmpty()) return null
        section = ""
        val retained = local.lineSequence().filter { field(it)?.let(edits::containsKey) != true }.toList()
        return buildString {
            for ((id, value) in edits) if (id.first.isEmpty()) appendLine(id.second + "=" + value)
            if (local.isNotEmpty()) appendLine(retained.joinToString("\n").trimEnd())
            for ((group, entries) in edits.entries.groupBy { it.key.first }) if (group.isNotEmpty()) {
                appendLine("[$group]")
                for ((id, value) in entries) appendLine(id.second + "=" + value)
            }
        }
    }

    private fun read(file: File): String? {
        if (!file.isFile || file.absoluteFile != file.canonicalFile || file.length() > MAX_BYTES) return null
        return try {
            file.readBytes().decodeToString(throwOnInvalidSequence = true).takeUnless { '\u0000' in it }
        } catch (_: java.nio.charset.CharacterCodingException) { null }
    }

    private fun target(root: BackupRoot, path: String): Pair<String, String>? = when {
        root == BackupRoot.CONFIG && path == "config" -> "config" to "config"
        root == BackupRoot.CONFIG && path.startsWith("conf/") && path.removePrefix("conf/") in addons ->
            "native-conf" to path.removePrefix("conf/")
        root == BackupRoot.CONFIG && path.startsWith("punctuation/") && path.removePrefix("punctuation/") in maps ->
            "punctuation" to path.removePrefix("punctuation/")
        root == BackupRoot.PINYIN_CONFIG && path == "symbols" -> "pinyin-config" to "symbols"
        else -> null
    }

    fun export(source: BackupSource, dir: File, owned: MutableList<File>): BackupSource? {
        // Keep legacy paths readable during inspection, but never emit unvalidated engine files.
        if (source.root != BackupRoot.CONFIG && source.root != BackupRoot.PINYIN_CONFIG) return source
        val (_, name) = target(source.root, source.path) ?: return null
        val text = filtered(name, read(source.file) ?: return null) ?: return null
        val staged = File.createTempFile("native-", ".txt", dir)
        owned.add(staged)
        staged.writeText(text)
        return source.copy(file = staged)
    }

    private fun entries(backup: InspectedBackup) = backup.manifest.entries.asSequence().mapNotNull { entry ->
        val (root, name) = target(entry.root, entry.path) ?: return@mapNotNull null
        val file = backup.files[BackupSchema.name(entry.root, entry.path)] ?: return@mapNotNull null
        val input = read(file) ?: return@mapNotNull null
        val validated = filtered(name, input) ?: return@mapNotNull null
        Triple(root, name, validated)
    }

    fun available(backup: InspectedBackup) = entries(backup).any()

    /** Called with both writer leases held. Staged files belong only to this invocation. */
    fun stage(backup: InspectedBackup, live: File, temp: File, owned: MutableList<File>) =
        entries(backup).map { (root, name, text) ->
            val path = BackupRestoreIntegrityScanner.location(root) + "/" + name
            val destination = BackupRestoreIntegrityScanner.child(live, path)
            val merged = if (root in setOf("native-conf", "config") && destination.exists())
                requireNotNull(filtered(name, text, requireNotNull(read(destination)))) else text
            val staged = File.createTempFile("setting-", ".txt", temp)
            owned.add(staged)
            staged.writeText(merged)
            PersonalFileRestore.Source.nativeSetting(root, name, staged)
        }.toList()
}
