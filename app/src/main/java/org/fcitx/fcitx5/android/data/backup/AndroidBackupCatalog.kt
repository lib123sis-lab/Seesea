// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.utils.Const
import org.fcitx.fcitx5.android.utils.versionCodeCompat
import org.json.JSONObject
import java.io.File

/** Android paths and packaged definitions, with all payload preparation delegated to the tested backend. */
object AndroidBackupCatalog {
    private fun cache(context: Context): File = File(context.cacheDir, "modular-backups").also {
        check(it.isDirectory || it.mkdirs()) { "无法创建备份缓存目录" }
    }.canonicalFile

    /** True when at least one LocalSend device is trusted, i.e. there are approvals worth noting. */
    fun hasSyncPeers(): Boolean = false

    /**
     * LocalSend trusts each peer's self-signed certificate by fingerprint, so there is no portable
     * pairing key left to seal into the backup.
     */
    @Suppress("UNUSED_PARAMETER")
    fun sealedSyncSecrets(context: Context): ByteArray? = null

    suspend fun prepare(context: Context, modules: Set<BackupModule>, checkCancelled: () -> Unit,
                        syncSecrets: ByteArray? = null,
                        includeUserDictionaries: Boolean = true,
                        previous: BackupPrevious? = null,
                        diagnostics: () -> Map<String, ByteArray> = { emptyMap() }): BackupExportPreparation.Prepared {
        val engineContext = FcitxApplication.getInstance().directBootAwareContext
        val external = requireNotNull(engineContext.getExternalFilesDir(null)) { "应用数据目录不可用" }
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val fingerprint = if (BackupModule.USER_CONTENT in modules)
            NativeBackupFingerprint.compute(File(context.applicationInfo.nativeLibraryDir)) else null
        val metadata = BackupMetadata(context.packageName, Const.versionName, info.versionCodeCompat,
            System.currentTimeMillis(), nativeRuntimeSha256 = fingerprint)
        val definitions = definitionsFor(context)
        checkCancelled()
        val learning = if (BackupModule.USER_CONTENT in modules)
            org.fcitx.fcitx5.android.data.learning.AndroidLearningEvidenceStorage.exportSnapshot() else null
        val learningEntries = if (BackupModule.USER_CONTENT in modules)
            org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.get(context).entries() else emptyList()
        val learningFactor = org.fcitx.fcitx5.android.data.ranking.LearningRecords.calibrationFactorFor(
            File(context.filesDir, "user-ranking/selection.log"))
        checkCancelled()
        val pins = if (BackupModule.USER_CONTENT in modules) BackupPinnedClipboard.encode(
            ClipboardManager.pinnedForBackup(BackupPinnedClipboard.LIMIT.toLong()).map {
                BackupPinnedClipboard.Item(it.text, it.pinned, it.deleted, it.timestamp, it.type, it.sensitive)
            }) else null
        checkCancelled()
        return org.fcitx.fcitx5.android.data.clipboard.PinnedImages.withBackupSources(context, BackupModule.USER_CONTENT in modules) { images ->
            BackupExportPreparation.prepare(external, cache(context), metadata, modules,
                { AndroidBackupPreferences.capture(context) }, {
                    val descriptor = context.assets.open("descriptor.json").use { it.readBytes() }
                    BackupResourceInventory.encode(external, descriptor, definitions)
                }, checkCancelled, pinnedClipboard = { pins }, pinnedImages = { images }, learningState = { learning },
                userRanking = {
                    if (BackupModule.USER_CONTENT in modules)
                        org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.get(context)
                            .exportTsv().toByteArray(Charsets.UTF_8)
                    else null
                },
                learningExtras = {
                    if (BackupModule.USER_CONTENT in modules) mapOf(
                        "learning-meta.json" to org.fcitx.fcitx5.android.data.ranking.LearningRecords.metaJson(
                            learningEntries, System.currentTimeMillis(), learningFactor),
                        "learning-summary.csv" to org.fcitx.fcitx5.android.data.ranking.LearningRecords.summaryCsv(
                            learningEntries),
                        "learning-aliases.tsv" to org.fcitx.fcitx5.android.data.ranking.LearningRecords.aliasTsv(
                            learningEntries)
                    ) else emptyMap()
                },
                inputTelemetry = {
                    if (BackupModule.USER_CONTENT in modules)
                        org.fcitx.fcitx5.android.data.telemetry.InputTelemetry.exportSnapshot(context)
                    else null
                },
                appState = { appState(context, definitions) }, syncSecrets = { syncSecrets },
                diagnostics = diagnostics,
                includeLegacyThemes = true,
                dictionary = { AndroidPortableBackup.dictionary(context) },
                packs = { org.fcitx.fcitx5.android.data.dict.DictionaryPacks.backupFiles(context) },
                appearance = { AndroidPortableBackup.appearance(context) },
                includeUserDictionaries = includeUserDictionaries, previous = previous)
        }
    }

    private fun definitionsFor(context: android.content.Context): List<BackupResourceInventory.Definition> {
        val definitions = mutableListOf<BackupResourceInventory.Definition>()
        fun read(path: String) = context.assets.open(path).bufferedReader().use { JSONObject(it.readText()) }
        val games = read("dictionaries/game-packs/manifest.json")
        require(games.getInt("version") == 1)
        val packs = games.getJSONArray("packs")
        for (i in 0 until packs.length()) {
            val pack = packs.getJSONObject(i)
            definitions.add(BackupResourceInventory.Definition(BackupResourceInventory.Kind.GAME,
                pack.getString("id"), games.getInt("releaseVersion").toString(), pack.getLong("bytes"), pack.getString("sha256")))
        }
        val downloads = read("dictionaries/downloads/manifest.json")
        require(downloads.getInt("version") == 1 && downloads.getString("kind") == "chinese-pinyin-dictionary")
        val resources = downloads.getJSONArray("resources")
        for (i in 0 until resources.length()) {
            val pack = resources.getJSONObject(i)
            definitions.add(BackupResourceInventory.Definition(BackupResourceInventory.Kind.DOWNLOAD,
                pack.getString("id"), pack.getString("version"), pack.getLong("bytes"), pack.getString("sha256")))
        }
        return definitions
    }

    private fun appState(context: android.content.Context,
                         definitions: List<BackupResourceInventory.Definition>): ByteArray {
        val engineContext = FcitxApplication.getInstance().directBootAwareContext
        val external = engineContext.getExternalFilesDir(null)
        val files = external?.let { File(it, "data/pinyin/dictionaries").list()?.toSet() }.orEmpty()
        val installed = definitions.filter { pack ->
            val name = pack.kind.prefix + pack.id + ".dict"
            name in files || "$name.disable" in files
        }.map { it.id }
        val personal = external?.let { root ->
            File(root, "data/pinyin/dictionaries").listFiles()?.map { it.name }
                ?.filter { (it.endsWith(".dict") || it.endsWith(".dict.disable")) &&
                    !it.startsWith("optional-game-") && !it.startsWith("optional-download-") } ?: emptyList()
        } ?: emptyList()
        val peers = emptyList<String>()
        // Model packs are 70-160 MB each; shipping them inside every backup would make the archive
        // unusable. Record which ones were installed instead, so a restore can tell the user what
        // to download or import again.
        val modelPacks = buildList {
            runCatching {
                org.fcitx.fcitx5.android.data.voice.VoicePackModels.packs().forEach { pack ->
                    if (org.fcitx.fcitx5.android.data.voice.VoicePackModels.isAvailable(context, pack)) {
                        add("voice:${pack.id}")
                    }
                }
            }
        }
        return BackupAppState.Companion.encode(BackupAppState(
            syncDeviceCount = peers.size,
            syncDeviceNames = peers,
            installedDictionaries = installed,
            personalDictionaries = personal,
            installedModelPacks = modelPacks,
            notes = listOf(
                "附近设备需要逐次确认接收，备份不包含设备连接记录。",
                "可重新下载的词库仅记录清单。",
                "备份仅记录语音模型清单，不包含模型文件。"
            )
        ))
    }

    fun pendingArchive(context: Context, token: String) = BackupExportPreparation.pendingArchive(cache(context), token)
    fun discard(context: Context, token: String) = BackupExportPreparation.discard(cache(context), token)
}
