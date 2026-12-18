// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.learning

import kotlinx.serialization.decodeFromString
import org.fcitx.fcitx5.android.utils.AtomicFiles
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets

open class LearningDataException(message: String) : IllegalArgumentException(message)

class LearningDataFormatException(message: String) : LearningDataException(message)

class LearningDataIntegrityException(message: String) : LearningDataException(message)

class LearningDataWriteException(message: String, cause: Throwable? = null) :
    LearningDataException(message) {
    init {
        if (cause != null) initCause(cause)
    }
}

/**
 * Imports a [LearningDataArchive] into the same two storage roots used by [LearningDataExport].
 *
 * Safety properties:
 * - every file is validated (kind/path allow-list, size, Base64, SHA-256) before any write;
 * - only files listed in the archive are touched, so an archive with omitted files is additive;
 * - every existing target is copied to `<name>.bak` before being replaced;
 * - if any write fails, every target is restored from the in-memory snapshot and the import throws.
 *
 * The import does not stop the input engine. Callers that expose this in settings should run it
 * while the IME is idle, or accept that a concurrently active pinyin engine may keep its in-memory
 * dictionary until the next reload. This limitation is documented rather than hidden.
 */
class LearningDataImport(
    private val externalFilesDir: File,
    private val filesDir: File,
    private val write: (File, ByteArray) -> Boolean = { file, bytes ->
        AtomicFiles.writeBytes(file, bytes, keepBackup = false)
    }
) {
    data class Report(
        val imported: List<String>,
        val backups: List<File>
    )

    private data class Validated(
        val kind: String,
        val file: File,
        val bytes: ByteArray
    )

    private data class Snapshot(
        val file: File,
        val bytes: ByteArray?
    )

    fun importFrom(file: File): Report {
        val archive = readArchive(file)
        val validated = validate(archive)
        for (entry in validated) {
            // Do not read an arbitrarily large existing target into memory just to snapshot it.
            if (entry.file.isFile && entry.file.length() > LearningDataExport.MAX_FILE_BYTES) {
                throw LearningDataFormatException("目标文件过大，拒绝导入：${entry.file.name}")
            }
        }
        val snapshots = validated.map { entry ->
            Snapshot(entry.file, if (entry.file.isFile) entry.file.readBytes() else null)
        }

        val backups = ArrayList<File>(snapshots.size)
        try {
            for (snapshot in snapshots) {
                val original = snapshot.bytes ?: continue
                val backup = backupFile(snapshot.file)
                require(write(backup, original)) { "无法备份原文件：${snapshot.file.name}" }
                backups += backup
            }
            for (entry in validated) {
                if (!write(entry.file, entry.bytes)) {
                    throw LearningDataWriteException("写入失败：${entry.file.name}")
                }
            }
        } catch (failure: LearningDataException) {
            rollback(snapshots, failure)
            throw failure
        } catch (failure: Exception) {
            rollback(snapshots, failure)
            throw LearningDataWriteException("写入失败，已尝试回滚", failure)
        }

        return Report(validated.map { it.kind }, backups)
    }

    private fun readArchive(file: File): LearningDataArchive {
        if (!file.isFile) throw LearningDataFormatException("导入文件不存在：${file.path}")
        if (file.length() > MAX_ARCHIVE_BYTES) throw LearningDataFormatException("导入文件过大")
        val text = file.readBytes().toString(StandardCharsets.UTF_8)
        return try {
            LearningDataExport.JSON.decodeFromString<LearningDataArchive>(text)
        } catch (failure: Exception) {
            throw LearningDataFormatException("学习数据 JSON 解析失败：${failure.message}")
        }
    }

    private fun validate(archive: LearningDataArchive): List<Validated> {
        if (archive.schemaVersion != LearningDataExport.SCHEMA_VERSION) {
            throw LearningDataFormatException("不支持的学习数据版本：${archive.schemaVersion}")
        }
        if (archive.exportedAt < 0) {
            throw LearningDataFormatException("学习数据导出时间不合法")
        }
        if (archive.files.size > LearningDataExport.SOURCES.size) {
            throw LearningDataFormatException("学习数据文件数量超过限制")
        }
        var total = 0L
        val seen = HashSet<String>(archive.files.size)
        return archive.files.map { entry ->
            val source = LearningDataExport.SOURCES.firstOrNull { it.kind == entry.kind }
                ?: throw LearningDataFormatException("未知学习数据类型：${entry.kind}")
            if (entry.path != source.path) {
                throw LearningDataFormatException("学习数据路径不匹配：${entry.path}")
            }
            if (!seen.add(entry.path)) {
                throw LearningDataFormatException("学习数据包含重复文件：${entry.path}")
            }
            if (entry.size < 0 || entry.size > LearningDataExport.MAX_FILE_BYTES) {
                throw LearningDataFormatException("学习数据文件大小不合法：${entry.path}")
            }
            total += entry.size
            if (total > LearningDataExport.MAX_TOTAL_BYTES) {
                throw LearningDataFormatException("学习数据总大小超过限制")
            }
            if (!entry.sha256.matches(Regex("[a-f0-9]{64}"))) {
                throw LearningDataFormatException("学习数据摘要格式不合法：${entry.path}")
            }
            val maxBase64 = (LearningDataExport.MAX_FILE_BYTES / 3 + 1) * 4
            if (entry.base64.length > maxBase64) {
                throw LearningDataFormatException("学习数据 Base64 过大：${entry.path}")
            }
            val bytes = try {
                LearningBase64.decode(entry.base64)
            } catch (failure: Exception) {
                throw LearningDataFormatException("学习数据 Base64 不合法：${entry.path}")
            }
            if (bytes.size.toLong() != entry.size) {
                throw LearningDataIntegrityException("学习数据大小不匹配：${entry.path}")
            }
            if (LearningDataDigest.sha256(bytes) != entry.sha256) {
                throw LearningDataIntegrityException("学习数据摘要不匹配：${entry.path}")
            }
            Validated(entry.kind, resolve(source), bytes)
        }
    }

    private fun resolve(source: LearningDataExport.Source): File =
        if (source.path.startsWith("data/")) File(externalFilesDir, source.path)
        else File(filesDir, source.path)

    private fun backupFile(target: File): File = File(target.parentFile ?: File("."), target.name + ".bak")

    private fun rollback(snapshots: List<Snapshot>, cause: Throwable) {
        for (snapshot in snapshots.asReversed()) {
            try {
                val restored = if (snapshot.bytes != null) {
                    write(snapshot.file, snapshot.bytes)
                } else {
                    snapshot.file.delete()
                }
                if (!restored) {
                    cause.addSuppressed(IOException("回滚失败：${snapshot.file.name}"))
                }
            } catch (rollbackFailure: Exception) {
                cause.addSuppressed(rollbackFailure)
            }
        }
    }

    private companion object {
        const val MAX_ARCHIVE_BYTES = 96L * 1024 * 1024
    }
}
