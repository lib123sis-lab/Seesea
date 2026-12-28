// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import java.io.File

/** Read-only native/custom-theme file catalogue. Never walks the app data directory.
 * Preferences and resource inventory require separate typed adapters; this class does not fabricate them.
 */
class BackupDataCatalog(externalFiles: File, private val includeUserDictionaries: Boolean = true) {
    private val external = externalFiles.canonicalFile

    internal companion object {
        val configNames = listOf("config", "profile") + NativePreferenceFiles.addons.map { "conf/$it" } +
            NativePreferenceFiles.maps.map { "punctuation/$it" }
        val pinyinConfigNames = listOf("sp.dat", "symbols")
        fun isThemeFile(name: String) = '/' !in name && (name.endsWith(".json") || name.endsWith("-src") || name.endsWith("-src.png") || name.endsWith("-cropped.png"))
    }

    private fun checked(relative: String): File? {
        val file = File(external, relative)
        // Check every ancestor even when a leaf is absent: never traverse a linked directory.
        var current = file
        while (current != external) {
            require(current.canonicalFile == current.absoluteFile) { "备份目录包含链接或越界路径" }
            current = current.parentFile ?: throw IllegalArgumentException("备份路径越界")
        }
        if (!file.exists()) return null
        require(file.isFile) { "备份源应为普通文件：$relative" }
        return file
    }

    private fun children(relative: String): List<String> {
        val directory = File(external, relative)
        var current = directory
        while (current != external) {
            require(current.canonicalFile == current.absoluteFile) { "备份目录包含链接或越界路径" }
            current = current.parentFile ?: throw IllegalArgumentException("备份路径越界")
        }
        if (!directory.exists()) return emptyList()
        require(directory.isDirectory) { "备份目录不是文件夹" }
        val names = directory.list() ?: throw IllegalArgumentException("无法读取备份目录")
        require(names.size <= 10000) { "备份目录条目过多" }
        return names.sorted()
    }

    fun sources(modules: Set<BackupModule>, includeLegacyThemes: Boolean = true): List<BackupSource> = buildList {
        fun addFile(root: BackupRoot, prefix: String, name: String) {
            checked("$prefix/$name")?.let { add(BackupSource(root, name, it)) }
        }
        if (BackupModule.USER_CONTENT in modules) {
            addFile(BackupRoot.ENGLISH_USER, "data/english", "hidden-words.txt")
            // XDG_DATA_HOME/pinyin paths confirmed in the recovered native runtime.
            for (name in listOf("user.dict", "user.history", "customphrase"))
                addFile(BackupRoot.PINYIN_USER, "data/pinyin", name)
            for (name in if (includeUserDictionaries) children("data/pinyin/dictionaries") else emptyList()) {
                // These two namespaces belong to GamePackStore, not user-imported dictionaries.
                if (name.startsWith("optional-game-") || name.startsWith("optional-download-")) continue
                if (name.endsWith(".dict") || name.endsWith(".dict.disable"))
                    addFile(BackupRoot.USER_DICTIONARIES, "data/pinyin/dictionaries", name)
            }
        }
        if (BackupModule.SETTINGS in modules) {
            // Deliberately explicit: unknown plugin configuration may contain credentials.
            for (name in configNames) {
                val prefix = if (name.startsWith("punctuation/")) "data" else "config"
                addFile(BackupRoot.CONFIG, prefix, name)
            }
            for (name in pinyinConfigNames)
                addFile(BackupRoot.PINYIN_CONFIG, "data/pinyin", name)
            // Matches ThemeFilesManager's immediate-file storage; no recursive arbitrary payloads.
            for (name in if (includeLegacyThemes) children("theme") else emptyList()) {
                if (isThemeFile(name))
                    addFile(BackupRoot.THEMES, "theme", name)
            }
        }
    }
}
