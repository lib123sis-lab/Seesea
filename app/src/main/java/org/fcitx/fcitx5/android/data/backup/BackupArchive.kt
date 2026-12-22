// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.utils.SafeZipExtractor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Portable archive writer and isolated inspection only; does not touch live settings or dictionaries. */
object BackupArchive {
    private const val MANIFEST = "manifest.json"
    private const val MANIFEST_LIMIT = 2 * 1024 * 1024
    private val limits = SafeZipExtractor.DEFAULT_LIMITS
    private val json = Json { prettyPrint = true }

    internal fun hash(file: File, limit: Long, output: OutputStream? = null, checkCancelled: () -> Unit = {}): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                checkCancelled()
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0) continue
                require(n <= limit - total) { "备份内容超过允许大小" }
                total += n
                digest.update(buffer, 0, n)
                output?.write(buffer, 0, n)
            }
        }
        return total to digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    internal fun checkedArchiveBytes(payloadBytes: Long, manifestBytes: Int): Long {
        require(payloadBytes >= 0 && manifestBytes in 0..MANIFEST_LIMIT &&
            payloadBytes <= limits.totalBytes - manifestBytes) { "备份内容与清单总大小超过限制" }
        return payloadBytes + manifestBytes
    }

    fun write(output: OutputStream, metadata: BackupMetadata, modules: Set<BackupModule>, sources: List<BackupSource>,
              checkCancelled: () -> Unit = {}, previous: BackupPrevious? = null): BackupManifest {
        checkCancelled()
        require(sources.size <= BackupSchema.FILE_LIMIT) { "备份文件过多" }
        var total = 0L
        val entries = sources.map { source ->
            checkCancelled()
            BackupSchema.name(source.root, source.path)
            require(source.root.module in modules && source.file.isFile) { "备份源不属于所选模块或不是文件" }
            val (bytes, sha) = hash(source.file, minOf(limits.fileBytes, limits.totalBytes - total), checkCancelled = checkCancelled)
            total += bytes
            BackupEntry(source.root, source.path, bytes, sha)
        }
        val manifest = BackupManifest(1, metadata, modules.sortedBy { it.ordinal }, entries)
        BackupSchema.validate(manifest, metadata.applicationId, metadata.versionCode)
        val encoded = json.encodeToString(manifest).toByteArray(Charsets.UTF_8)
        require(encoded.size <= MANIFEST_LIMIT) { "备份清单过大" }
        checkedArchiveBytes(total, encoded.size)
        val inherited = previous?.manifest?.entries?.toHashSet().orEmpty()
        ZipOutputStream(output.buffered()).use { zip ->
            for ((source, entry) in sources.zip(entries)) {
                checkCancelled()
                if (entry in inherited && entry.path != "learning-meta.json") continue
                zip.putNextEntry(ZipEntry(BackupSchema.name(entry.root, entry.path)))
                val actual = hash(source.file, entry.bytes, zip, checkCancelled)
                require(actual.first == entry.bytes && actual.second == entry.sha256) { "源文件在备份期间变化，请重试" }
                zip.closeEntry()
            }
            checkCancelled()
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(encoded)
            zip.closeEntry()
            previous?.let {
                it.parent.validate()
                zip.putNextEntry(ZipEntry(BackupChain.MARKER))
                zip.write(json.encodeToString(it.parent).toByteArray())
                zip.closeEntry()
            }
        }
        return manifest
    }

    fun inspect(staging: File, expectedPackage: String, checkCancelled: () -> Unit = {},
                currentVersionCode: Long = Long.MAX_VALUE): InspectedBackup {
        checkCancelled()
        val root = staging.canonicalFile
        require(root.isDirectory) { "备份临时目录不存在" }
        val manifestFile = File(root, MANIFEST)
        require(manifestFile.canonicalFile == manifestFile.absoluteFile) { "备份清单不能是链接或越界路径" }
        require(manifestFile.isFile) { "备份缺少清单" }
        val bytes = ByteArrayOutputStream()
        manifestFile.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                checkCancelled()
                val n = input.read(buffer)
                if (n < 0) break
                require(n <= MANIFEST_LIMIT - bytes.size()) { "备份清单过大" }
                bytes.write(buffer, 0, n)
            }
        }
        // Reject malformed UTF-8 rather than silently replacing archive metadata characters.
        val text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
        val manifest = json.decodeFromString<BackupManifest>(text)
        BackupSchema.validate(manifest, expectedPackage, currentVersionCode)
        checkedArchiveBytes(manifest.entries.sumOf { it.bytes }, bytes.size())
        val expected = manifest.entries.associateBy { BackupSchema.name(it.root, it.path) }
        val payload = linkedMapOf<String, File>()
        val canonicalPayloads = hashSetOf<String>()
        val prefix = root.path + File.separator
        var nodes = 0
        val directories = hashSetOf<String>()
        for (file in root.walkTopDown().onEnter { dir ->
            checkCancelled()
            val canonical = dir.canonicalFile
            require((canonical == root || canonical.path.startsWith(prefix)) && directories.add(canonical.path)) { "备份目录包含越界或重复链接" }
            true
        }) {
            checkCancelled()
            require(++nodes <= BackupSchema.NODE_LIMIT) { "备份目录过多" }
            if (file == root) continue
            val canonical = file.canonicalFile
            require(canonical.path.startsWith(prefix)) { "备份内容路径越界" }
            if (file.isDirectory) continue
            require(file.isFile) { "备份中存在非常规文件" }
            val relative = file.relativeTo(root).invariantSeparatorsPath
            if (relative == MANIFEST) continue
            val entry = expected[relative] ?: throw IllegalArgumentException("备份中存在清单外文件")
            val actual = hash(file, entry.bytes, checkCancelled = checkCancelled)
            require(actual.first == entry.bytes && actual.second == entry.sha256) { "备份内容大小或摘要不符" }
            require(canonicalPayloads.add(canonical.path)) { "备份中存在重复目标文件" }
            payload[relative] = file
        }
        require(payload.size == expected.size) { "备份内容不完整" }
        return InspectedBackup(manifest, payload)
    }
}
