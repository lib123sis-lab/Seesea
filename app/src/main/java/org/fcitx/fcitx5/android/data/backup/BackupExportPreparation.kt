// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.data.ranking.RankingFeedback
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker

import org.fcitx.fcitx5.android.utils.SafeZipExtractor
import java.io.Closeable
import java.io.File
import java.io.IOException

/** Creates an independent archive before a document picker is launched. No live-data writes. */
object BackupExportPreparation {
    class Prepared internal constructor(private val directory: File, val manifest: BackupManifest) : Closeable {
        val archive: File get() = File(directory, "archive.zip")
        override fun close() = cleanup(directory)
    }

    private val ownedNames = listOf(
        "values.json", "inventory.json", "pinned.json", "state.bin",
        "usage.tsv", "learning-meta.json", "learning-summary.csv", "learning-aliases.tsv", RankingFeedback.SELECTIONS, RankingFeedback.SKIPS,
        "events.tsv", "entries.json", "appearance.json",
        BackupAppState.FILE_NAME, BackupAppState.SECRETS_FILE_NAME, "archive.zip"
    )
    private fun pendingDirectory(cache: File, token: String): File {
        require(token.matches(Regex("fcitx-import-[a-f0-9-]{36}"))) { "备份会话标识不合法" }
        val directory = File(cache.canonicalFile, token)
        require(directory.canonicalFile == directory.absoluteFile) { "备份缓存路径不合法" }
        return directory
    }

    fun pendingArchive(cache: File, token: String): File {
        val directory = pendingDirectory(cache, token)
        val archive = File(directory, "archive.zip")
        require(directory.isDirectory && archive.canonicalFile == archive.absoluteFile && archive.isFile &&
            archive.length() in 1..(1024L * 1024 * 1024 + 32L * 1024 * 1024)) { "备份缓存已失效，请重新导出" }
        return archive
    }

    fun discard(cache: File, token: String) = cleanup(pendingDirectory(cache, token))
    private fun cleanup(directory: File) {
        require(directory.name.matches(Regex("fcitx-import-[a-f0-9-]{36}")) &&
            directory.canonicalFile == directory.absoluteFile) { "备份缓存路径不合法" }
        if (!directory.exists()) return
        for (name in ownedNames) {
            val file = File(directory, name)
            require(file.canonicalFile == file.absoluteFile) { "备份缓存包含链接" }
            if (file.exists() && (!file.isFile || !file.delete())) throw IOException("无法清理备份缓存文件")
        }
        if (!directory.delete()) throw IOException("备份缓存包含未知文件，已保留")
    }

    fun prepare(externalFiles: File, cache: File, metadata: BackupMetadata, modules: Set<BackupModule>,
                preferences: () -> ByteArray, inventory: () -> ByteArray, checkCancelled: () -> Unit = {},
                pinnedClipboard: () -> ByteArray? = { null }, includeLegacyThemes: Boolean = false, pinnedImages: () -> List<BackupSource> = { emptyList() }, learningState: () -> ByteArray? = { null },
                userRanking: () -> ByteArray? = { null },
                diagnostics: () -> Map<String, ByteArray> = { emptyMap() },
                learningExtras: () -> Map<String, ByteArray> = { emptyMap() },
                inputTelemetry: () -> ByteArray? = { null },
                appState: () -> ByteArray? = { null }, syncSecrets: () -> ByteArray? = { null },
                includeUserDictionaries: Boolean = true,
                dictionary: () -> ByteArray? = { null },
                packs: () -> List<File> = { emptyList() },
                previous: BackupPrevious? = null,
                ranking: UserCandidateRanker? = null, learningFactor: Double = 1.0,
                appearance: () -> Pair<ByteArray, List<BackupSource>>? = { null }): Prepared {
        require(modules.isNotEmpty()) { "请至少选择一个备份模块" }
        val directory = SafeZipExtractor.createStagingDirectory(cache.canonicalFile)
        val diagnosticFiles = mutableListOf<File>()
        fun cleanupDiagnostics() {
            require(directory.canonicalFile == directory.absoluteFile) { "备份缓存路径不合法" }
            for (file in diagnosticFiles) {
                require(file.parentFile == directory && file.canonicalFile == file.absoluteFile) { "备份缓存包含链接" }
                if (file.exists() && (!file.isFile || !file.delete())) throw IOException("无法清理临时诊断文件")
            }
        }
        try {
            checkCancelled()
            // New exports focus on irreplaceable personal data. Keep legacy theme inspection separate.
            val sources = BackupDataCatalog(externalFiles, includeUserDictionaries)
                .sources(modules, includeLegacyThemes).mapNotNull { source ->
                    NativePreferenceFiles.export(source, directory, diagnosticFiles)
                }.toMutableList()
            fun generated(root: BackupRoot, name: String, bytes: ByteArray) {
                val maxBytes = when (root) {
                    BackupRoot.MY_DICTIONARY -> PortableDictionary.MAX_BYTES
                    BackupRoot.USER_RANKING -> BackupRanking.limit(name)
                    else -> 2 * 1024 * 1024
                }
                require(bytes.size <= maxBytes) { "备份模块清单过大" }
                val file = File(directory, name)
                file.writeBytes(bytes)
                sources.add(BackupSource(root, name, file))
                checkCancelled()
            }
            if (BackupModule.SETTINGS in modules) {
                generated(BackupRoot.PREFERENCES, "values.json", preferences())
                appearance()?.let { (bytes, assets) ->
                    generated(BackupRoot.APPEARANCE, "appearance.json", bytes)
                    sources.addAll(assets)
                }
            }
            if (BackupModule.USER_CONTENT in modules) {
                dictionary()?.let { generated(BackupRoot.MY_DICTIONARY, "entries.json", it) }
                if (includeUserDictionaries) packs().forEach {
                    sources.add(BackupSource(BackupRoot.DICT_PACKS, it.name, it))
                }
            }
            if (BackupModule.RESOURCES in modules) generated(BackupRoot.RESOURCE_INVENTORY, "inventory.json", inventory())
            if (BackupModule.USER_CONTENT in modules) diagnostics().forEach { (name, bytes) ->
                require(name.matches(Regex("[A-Za-z0-9._-]{1,64}"))) { "诊断文件名不合法" }
                require(bytes.size <= 2 * 1024 * 1024) { "备份模块清单过大" }
                // Archive entry names may equal archive.zip or another generated payload name.
                // Never use them as staging paths; only remove files this preparation created.
                val file = File.createTempFile("diagnostic-", ".tmp", directory)
                diagnosticFiles.add(file)
                file.writeBytes(bytes)
                sources.add(BackupSource(BackupRoot.DIAGNOSTICS, name, file))
                checkCancelled()
            }
            if (BackupModule.SETTINGS in modules) appState()?.let { bytes ->
                BackupAppState.decode(bytes)
                generated(BackupRoot.APP_STATE, BackupAppState.FILE_NAME, bytes)
            }
            if (BackupModule.SETTINGS in modules) syncSecrets()?.let { bytes ->
                require(bytes.isNotEmpty() && bytes.size <= 128 * 1024) { "加密的配对密钥大小不合法" }
                generated(BackupRoot.APP_STATE, BackupAppState.SECRETS_FILE_NAME, bytes)
            }
            if (BackupModule.USER_CONTENT in modules) pinnedClipboard()?.let { bytes ->
                BackupPinnedClipboard.decode(bytes)
                generated(BackupRoot.PINNED_CLIPBOARD, "pinned.json", bytes)
            }
            if (BackupModule.USER_CONTENT in modules) learningState()?.let { bytes ->
                BackupLearningState.validate(bytes)
                generated(BackupRoot.LEARNING_STATE, "state.bin", bytes)
            }
            if (BackupModule.USER_CONTENT in modules && ranking != null) {
                sources += BackupRanking.stage(directory, ranking, metadata.exportedAt, learningFactor, checkCancelled)
            } else if (BackupModule.USER_CONTENT in modules) userRanking()?.let { bytes ->
                require(bytes.size <= BackupRanking.limit("usage.tsv"))
                require(org.fcitx.fcitx5.android.data.ranking.RankingBackupIO.read(bytes.inputStream()) {
                    UserCandidateRanker.parseBackup(it)
                } != null) { "学习记录格式不正确" }
                generated(BackupRoot.USER_RANKING, "usage.tsv", bytes)
                if (BackupModule.USER_CONTENT in modules) {
                    for ((name, extra) in learningExtras()) {
                        require(name in setOf("learning-meta.json", "learning-summary.csv", "learning-aliases.tsv", RankingFeedback.SELECTIONS, RankingFeedback.SKIPS)) {
                            "不支持的学习记录清单"
                        }
                        generated(BackupRoot.USER_RANKING, name, extra)
                    }
                }
            }
            if (BackupModule.USER_CONTENT in modules) inputTelemetry()?.let { bytes ->
                generated(BackupRoot.INPUT_TELEMETRY, "events.tsv", bytes)
            }
            if (BackupModule.USER_CONTENT in modules) {
                val images=pinnedImages()
                require(images.all { it.root==BackupRoot.PINNED_IMAGES })
                require(images.size<=100 && images.sumOf { it.file.length() }<=128L*1024*1024)
                sources.addAll(images)
            }
            val manifest = File(directory, "archive.zip").outputStream().use { output ->
                BackupArchive.write(output, metadata, modules, sources, checkCancelled, previous)
            }
            cleanupDiagnostics()
            for (name in ownedNames.dropLast(1)) {
                val file = File(directory, name)
                if (file.exists() && !file.delete()) throw IOException("无法清理临时备份模块")
            }
            checkCancelled()
            return Prepared(directory, manifest)
        } catch (e: Exception) {
            try { cleanupDiagnostics() } catch (cleanup: Exception) { e.addSuppressed(cleanup) }
            try { cleanup(directory) } catch (cleanup: Exception) { e.addSuppressed(cleanup) }
            throw e
        }
    }
}
