// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/** Converts an already isolated old UserDataManager ZIP tree, without applying anything to live data. */
object LegacyBackupConverter {
    @Serializable
    private data class Metadata(val packageName: String, val versionCode: Long,
                                val versionName: String, val exportTime: Long)

    class Converted internal constructor(private val prepared: BackupExportPreparation.Prepared) : Closeable {
        val archive: File get() = prepared.archive
        val manifest: BackupManifest get() = prepared.manifest
        val warnings = listOf("旧备份没有原始SHA256；转换摘要仅校验本次读取，不能证明原备份来源或完整性。",
            "密钥、同步身份、私人剪贴板、录音和大型资源不转换；原备份保留。",
            "原生学习文件仍需格式兼容检查，转换不代表已经可以恢复。")
        override fun close() = prepared.close()
    }

    private fun checkedPath(root: File, relative: String): File {
        val file = File(root, relative)
        var current = file
        while (current != root) {
            require(current.canonicalFile == current.absoluteFile) { "旧备份路径包含链接或越界" }
            current = current.parentFile ?: throw IllegalArgumentException("旧备份路径越界")
        }
        return file
    }

    private fun checkedFile(root: File, relative: String): File? {
        val file = checkedPath(root, relative)
        if (!file.exists()) return null
        require(file.isFile) { "旧备份应为普通文件" }
        return file
    }

    private fun read(file: File, limit: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(n <= limit - bytes.size()) { "旧备份清单或偏好过大" }
                bytes.write(buffer, 0, n)
            }
        }
        return bytes.toByteArray()
    }

    fun prepare(staging: File, cache: File, expectedPackage: String, modules: Set<BackupModule>,
                allowedPreferences: Map<String, Set<String>>, checkCancelled: () -> Unit = {}): Converted {
        checkCancelled()
        val root = staging.absoluteFile
        require(root == root.canonicalFile && root.isDirectory) { "旧备份隔离目录不合法" }
        val outputCache = cache.canonicalFile
        require(outputCache != root && !outputCache.path.startsWith(root.path + File.separator)) { "转换缓存不能位于原备份内" }
        require(modules.isNotEmpty() && BackupModule.RESOURCES !in modules) { "旧备份没有可验证的资源清单，请选择个人内容或设置" }
        require(expectedPackage.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) { "应用包名不合法" }
        require(allowedPreferences.size <= 64 && allowedPreferences.keys.all {
            it.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) && it != "." && it != ".."
        }) { "旧偏好存储名称不合法" }
        require(checkedFile(root, "manifest.json") == null) { "备份同时包含新旧清单，拒绝猜测格式" }
        val metadataFile = requireNotNull(checkedFile(root, "metadata.json")) { "旧备份缺少metadata.json" }
        val metadata = try {
            val bytes = read(metadataFile, 65536)
            val text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            Json { ignoreUnknownKeys = true }.decodeFromString<Metadata>(text)
        } catch (_: Exception) { throw IllegalArgumentException("旧备份元数据格式不兼容") }
        require(BackupSchema.compatiblePackage(metadata.packageName, expectedPackage) && metadata.versionCode > 0 && metadata.exportTime >= 0 &&
            metadata.versionName.isNotBlank() && metadata.versionName.length <= 64) { "旧备份包名或版本信息不兼容" }
        val preserved = BackupMetadata(metadata.packageName, metadata.versionName, metadata.versionCode, metadata.exportTime)
        // Unlike the live engine's trusted external root, this directory comes from an archive.
        // Check it before BackupDataCatalog canonicalizes its own root.
        val external = checkedPath(root, "external")
        require(!external.exists() || external.isDirectory) { "旧备份external不是目录" }
        val prepared = BackupExportPreparation.prepare(external, outputCache, preserved, modules, {
            val preferenceRoot = checkedPath(root, "shared_prefs")
            require(!preferenceRoot.exists() || preferenceRoot.isDirectory) { "旧备份shared_prefs不是目录" }
            val stores = allowedPreferences.mapValues { (store, keys) ->
                checkCancelled()
                val filename = if (store == "default") "${metadata.packageName}_preferences.xml" else "$store.xml"
                checkedFile(root, "shared_prefs/$filename")?.let {
                    LegacyBackupPreferences.decode(read(it, 2 * 1024 * 1024), keys, checkCancelled)
                } ?: emptyMap()
            }
            BackupPreferenceValues.encode(stores, allowedPreferences)
        }, { error("旧格式没有资源清单") }, checkCancelled, includeLegacyThemes = true)
        return Converted(prepared)
    }
}
