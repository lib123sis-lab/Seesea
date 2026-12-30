// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.data.ranking.RankingFeedback

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.fcitx.fcitx5.android.utils.SafeZipExtractor

/** Shared by writing and inspection. Never open an entry before its schema is accepted. */
internal object BackupSchema {
    const val FILE_LIMIT = 10000
    const val NODE_LIMIT = 50000
    private val limits = SafeZipExtractor.DEFAULT_LIMITS

    private fun validatePath(path: String) {
        require(path.isNotEmpty() && path.toByteArray(Charsets.UTF_8).size <= 1024 &&
            '\\' !in path && ':' !in path && path.none { it.code < 32 || it.code == 127 } &&
            path.split('/').none { it.isBlank() || it == "." || it == ".." }) { "备份文件相对路径不合法" }
    }

    fun name(root: BackupRoot, path: String): String {
        validatePath(path)
        when (root) {
            BackupRoot.MY_DICTIONARY -> require(path == "entries.json")
            BackupRoot.DICT_PACKS -> require(path.matches(Regex("[0-9a-f]{32}[.]dpack")))
            BackupRoot.APPEARANCE, BackupRoot.PREFERENCES, BackupRoot.PINYIN_CONFIG, BackupRoot.APP_STATE ->
                require(acceptsSetting(root, path)) { "不支持的设置文件" }
            BackupRoot.LEARNING_STATE -> require(path == "state.bin") { "不是受支持的纠偏记录" }
            BackupRoot.USER_RANKING -> require(path in setOf(
                "usage.tsv", "learning-meta.json", "learning-summary.csv", "learning-aliases.tsv", RankingFeedback.SELECTIONS, RankingFeedback.SKIPS
            )) { "不是受支持的学习记录" }
            BackupRoot.PINYIN_USER -> require(path in setOf("user.dict", "user.history", "customphrase")) { "不是受支持的个人词库文件" }
            BackupRoot.ENGLISH_USER -> require(path == "hidden-words.txt") { "不是受支持的英文个人数据文件" }
            BackupRoot.PINNED_IMAGES -> require(org.fcitx.fcitx5.android.data.clipboard.PinnedImageAssets.validName(path)) { "不是受支持的钉住图片" }
            BackupRoot.PINNED_CLIPBOARD -> require(path == "pinned.json") { "不是受支持的钉住内容清单" }
            BackupRoot.INPUT_TELEMETRY -> require(path == "events.tsv") { "不是受支持的输入统计文件" }
            BackupRoot.RESOURCE_INVENTORY -> require(path == "inventory.json") { "资源模块只保存清单" }
            else -> Unit // Actual Android restore destinations remain the catalogue's responsibility.
        }
        return "entries/${root.id}/$path"
    }

    // The envelope is verified in full. Only the current catalogue can grant a restore target.
    @Serializable
    private data class WireManifest(val schemaVersion: Int, val metadata: BackupMetadata,
        val modules: List<String>, val entries: List<WireEntry>)

    @Serializable
    internal data class WireEntry(val root: String, val path: String, val bytes: Long, val sha256: String)

    internal data class Admission(val manifest: BackupManifest, val contents: Map<String, WireEntry>)
    private val reader = Json { ignoreUnknownKeys = true }
    private val moduleNames = BackupModule.entries.associateBy {
        reader.encodeToJsonElement(BackupModule.serializer(), it).jsonPrimitive.content
    }
    private val roots = BackupRoot.entries.associateBy { it.id }
    private val validId = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}")
    private val digest = Regex("[a-f0-9]{64}")

    fun admit(text: String, expectedPackage: String, version: Long): Admission {
        val raw = reader.decodeFromString<WireManifest>(text)
        require(raw.modules.size in 1..64 && raw.modules.distinct().size == raw.modules.size &&
            raw.modules.all(validId::matches)) { "备份模块为空、重复或不合法" }
        require(raw.entries.size <= FILE_LIMIT) { "备份文件过多" }
        val contents = linkedMapOf<String, WireEntry>()
        val admitted = mutableListOf<BackupEntry>()
        var total = 0L
        for (item in raw.entries) {
            require(validId.matches(item.root))
            validatePath(item.path)
            require(item.bytes in 0..limits.fileBytes && item.bytes <= limits.totalBytes - total)
            total += item.bytes
            require(digest.matches(item.sha256))
            val key = "entries/${item.root}/${item.path}"
            require(contents.put(key, item) == null) { "备份清单包含重复文件" }
            val root = roots[item.root] ?: continue
            // Obsolete settings files are not an error in an otherwise compatible backup.
            if (root.module == BackupModule.SETTINGS && !acceptsSetting(root, item.path)) continue
            admitted += BackupEntry(root, item.path, item.bytes, item.sha256)
        }
        val manifest = BackupManifest(raw.schemaVersion, raw.metadata, raw.modules.mapNotNull(moduleNames::get), admitted)
        validate(manifest, expectedPackage, version)
        return Admission(manifest, contents)
    }

    private fun acceptsSetting(root: BackupRoot, path: String): Boolean = when (root) {
        BackupRoot.CONFIG -> path in BackupDataCatalog.configNames
        BackupRoot.THEMES -> BackupDataCatalog.isThemeFile(path)
        BackupRoot.PREFERENCES -> path == "values.json"
        BackupRoot.APPEARANCE -> path == "appearance.json" || path == PortableAppearance.BACKGROUND ||
            path.matches(Regex("[0-9a-f]{64}[.]font"))
        BackupRoot.APP_STATE -> path == "app-state.json" || path == BackupAppState.SECRETS_FILE_NAME
        BackupRoot.PINYIN_CONFIG -> path in BackupDataCatalog.pinyinConfigNames
        else -> false
    }

    private val seeseaPackages = setOf(
        "seesea.ime", "seesea.ime.debug",
        "org.fcitx.fcitx5.android", "org.fcitx.fcitx5.android.debug"
    )

    internal fun compatiblePackage(source: String, target: String): Boolean =
        source == target || (source in seeseaPackages && target in seeseaPackages)

    fun validate(manifest: BackupManifest, expectedPackage: String, currentVersionCode: Long) {
        require(manifest.schemaVersion == 1) { "不支持的备份格式版本" }
        require(compatiblePackage(manifest.metadata.applicationId, expectedPackage) &&
            expectedPackage.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) { "备份包名不匹配" }
        require(manifest.metadata.versionName.isNotBlank() && manifest.metadata.versionName.length <= 64 &&
            manifest.metadata.versionCode > 0 && manifest.metadata.exportedAt >= 0) { "备份版本信息不合法" }
        // A newer app may write fields or preference keys this build cannot interpret; refuse it
        // up front so the user sees "update the app" instead of a half-applied restore.
        require(manifest.metadata.versionCode <= currentVersionCode) { "不支持的备份格式版本：备份由较新版本创建" }
        require(manifest.metadata.nativeRuntimeSha256 == null || manifest.metadata.nativeRuntimeSha256.matches(Regex("[a-f0-9]{64}"))) { "原生兼容标识不合法" }
        require(manifest.modules.isNotEmpty() && manifest.modules.distinct().size == manifest.modules.size) { "备份模块为空或重复" }
        require(manifest.entries.size <= FILE_LIMIT) { "备份文件过多" }
        val packs = manifest.entries.filter { it.root == BackupRoot.DICT_PACKS }
        org.fcitx.fcitx5.android.data.dict.DictionaryPacks.validateSizes(packs.map { it.bytes })
        val names = hashSetOf<String>()
        var total = 0L
        for (entry in manifest.entries) {
            require(entry.root.module in manifest.modules) { "备份文件不属于已选模块" }
            require(names.add(name(entry.root, entry.path))) { "备份清单包含重复文件" }
            require(entry.bytes >= 0 && entry.bytes <= limits.fileBytes && entry.bytes <= limits.totalBytes - total) { "备份文件大小超过限制" }
            if (entry.root == BackupRoot.PINNED_IMAGES) require(entry.bytes in 1..(16L*1024*1024) &&
                entry.sha256 == entry.path.substringBefore('.')) { "钉住图片大小或摘要不匹配" }
            if (entry.root == BackupRoot.LEARNING_STATE) require(entry.bytes in 64..org.fcitx.fcitx5.android.data.learning.CorrectionLearning.MAX_STATE_BYTES.toLong()) { "纠偏记录大小不合法" }
            if (entry.root == BackupRoot.USER_RANKING) require(entry.bytes in 0L..org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.MAX_IMPORT_BYTES.toLong()) { "学习记录大小不合法" }
            if (entry.root == BackupRoot.INPUT_TELEMETRY) require(entry.bytes in 0..(2L * 1024 * 1024)) { "输入统计大小不合法" }
            if (entry.root == BackupRoot.MY_DICTIONARY) require(entry.bytes in 1..PortableDictionary.MAX_BYTES)
            if (entry.root == BackupRoot.APPEARANCE) {
                if (entry.path.endsWith(".font")) require(entry.path.removeSuffix(".font") == entry.sha256)
                val limit = if (entry.path == "appearance.json") 2 else 32
                require(entry.bytes in 1..(limit * 1024L * 1024))
            }
            if (entry.root == BackupRoot.ENGLISH_USER) require(entry.bytes <= 1024 * 1024) { "英文个人数据过大" }
            total += entry.bytes
            require(entry.sha256.matches(Regex("[a-f0-9]{64}"))) { "备份摘要格式不合法" }
        }
        val directories = hashSetOf<String>()
        for (file in names) {
            var parent = file.substringBeforeLast('/', "")
            while (parent.isNotEmpty()) {
                require(parent !in names) { "备份文件与目录路径冲突" }
                directories.add(parent)
                require(names.size + directories.size + 1 <= NODE_LIMIT) { "备份目录过多" }
                parent = parent.substringBeforeLast('/', "")
            }
        }
        require(names.size + directories.size + 1 <= NODE_LIMIT) { "备份目录过多" }
    }
}
