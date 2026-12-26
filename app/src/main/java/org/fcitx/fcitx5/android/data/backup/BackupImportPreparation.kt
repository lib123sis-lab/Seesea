// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.utils.SafeZipExtractor
import java.io.Closeable
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Isolated schema1 inspection only. Never stops the engine or writes a live restore target. */
object BackupImportPreparation {
    data class LegacyOptions(val modules: Set<BackupModule>, val allowedPreferences: Map<String, Set<String>>)
    class Prepared internal constructor(private val directory: File, private val expectedPackage: String,
                                       val inspected: InspectedBackup, private val ownerDirectory: File = directory,
                                       val convertedFromLegacy: Boolean = false, val warnings: List<String> = emptyList(),
                                       private val currentVersionCode: Long = Long.MAX_VALUE) : Closeable {
        private var closed = false
        // File length and mtime can both survive a same-size replacement.
        fun reinspect(checkCancelled: () -> Unit = {}): InspectedBackup {
            check(!closed) { "导入预览已关闭，请重新选择备份" }
            val fresh = BackupArchive.inspect(directory, expectedPackage, checkCancelled, currentVersionCode)
            require(fresh.manifest == inspected.manifest) { "备份预览后清单发生变化，请重新选择" }
            return fresh
        }
        // Delta assembly may inherit an obsolete entry. It stays in staging and is hashed again
        // against the target manifest, never exposed as an eligible restore file.
        internal fun verifiedContents() = BackupSchema.admit(File(directory, "manifest.json").readText(),
            expectedPackage, currentVersionCode).contents
        internal fun verifiedFile(name: String) = File(directory, name).also {
            require(!closed && it.isFile && it.canonicalFile == it.absoluteFile &&
                it.path.startsWith(directory.path + File.separator))
        }
        override fun close() {
            if (closed) return
            cleanup(ownerDirectory)
            closed = true
        }
    }

    private fun cleanup(directory: File) {
        require(directory.name.matches(Regex("fcitx-import-[a-f0-9-]{36}")) &&
            directory.absoluteFile == directory.canonicalFile) { "导入缓存路径不合法" }
        if (!directory.exists()) return
        // Preflight the whole owned tree before deleting anything; never follow a substituted link.
        val files = arrayListOf<File>()
        val rootPath = directory.path + File.separator
        for (file in directory.walkTopDown().onEnter { dir ->
            require(dir.canonicalFile == dir.absoluteFile) { "导入缓存包含链接，已保留" }
            true
        }) {
            require(files.size < 50000 && file.canonicalFile == file.absoluteFile &&
                (file == directory || file.path.startsWith(rootPath))) { "导入缓存边界异常，已保留" }
            require(file.isFile || file.isDirectory) { "导入缓存包含非常规文件，已保留" }
            files.add(file)
        }
        for (file in files.asReversed()) {
            require(file.canonicalFile == file.absoluteFile) { "导入缓存路径已变化，已保留" }
            if (!file.delete()) throw IOException("无法清理导入缓存")
        }
    }

    /** Owns and closes input even if directory creation, extraction or validation fails. */
    fun prepare(input: InputStream, cache: File, expectedPackage: String,
                nodeLimit: Int = 50000, legacy: LegacyOptions? = null, checkCancelled: () -> Unit = {},
                currentVersionCode: Long = Long.MAX_VALUE,
                lookup: (BackupParent) -> InputStream? = { null }, depth: Int = 0): Prepared {
        var ownedDirectory: File? = null
        try {
            return input.use { source ->
            require(nodeLimit in 1..50000) { "导入节点限额不合法" }
            val legacyOptions = legacy?.let { LegacyOptions(it.modules.toSet(), it.allowedPreferences.mapValues { entry -> entry.value.toSet() }) }
            val directory = SafeZipExtractor.createStagingDirectory(cache.canonicalFile)
            ownedDirectory = directory
            checkCancelled()
            val checked = object : FilterInputStream(source) {
                private var consumed = 0L
                private fun count(n: Int): Int {
                    if (n > 0) {
                        consumed += n
                        require(consumed <= 1024L * 1024 * 1024 + 32L * 1024 * 1024) { "备份压缩文件过大" }
                    }
                    return n
                }
                override fun read(): Int { checkCancelled(); val value = source.read(); count(if (value < 0) 0 else 1); return value }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    checkCancelled(); return count(source.read(buffer, offset, length))
                }
                // The surrounding input.use owns the original provider stream.
                override fun close() = Unit
            }
            val nodes = hashSetOf(directory.path)
            fun extract(stream: InputStream, destination: File) {
                val boundedZip = object : ZipInputStream(stream) {
                    override fun getNextEntry(): java.util.zip.ZipEntry? {
                        val entry = super.getNextEntry() ?: return null
                        var path = File(destination, entry.name.replace('\\', '/')).canonicalFile
                        require(path == destination || path.path.startsWith(destination.path + File.separator)) { "压缩包路径超出导入临时目录" }
                        // Count implicit parents before mkdir, across original and converted payloads.
                        while (path != destination) {
                            nodes.add(path.path)
                            require(nodes.size <= nodeLimit) { "备份解压目录节点过多" }
                            path = path.parentFile ?: throw IllegalArgumentException("备份目录路径不合法")
                        }
                        return entry
                    }
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        checkCancelled()
                        return super.read(buffer, offset, length)
                    }
                }
                boundedZip.use { SafeZipExtractor.extract(it, destination) }
            }
            extract(checked, directory)
            checkCancelled()
            val modern = File(directory, "manifest.json").exists()
            val old = File(directory, "metadata.json").exists()
            require(!(modern && old)) { "备份同时包含新旧清单，拒绝猜测格式" }
            if (File(directory, BackupChain.MARKER).exists()) {
                require(modern && !old)
                BackupChain.materialize(directory, cache, expectedPackage, currentVersionCode, depth, lookup, checkCancelled)
            }
            if (!modern && old && legacyOptions != null) {
                LegacyBackupConverter.prepare(directory, cache, expectedPackage, legacyOptions.modules,
                    legacyOptions.allowedPreferences, checkCancelled).use { converted ->
                    require(nodes.size < nodeLimit) { "备份解压目录节点过多" }
                    val convertedDirectory = SafeZipExtractor.createStagingDirectory(directory)
                    nodes.add(convertedDirectory.path)
                    extract(converted.archive.inputStream(), convertedDirectory)
                    checkCancelled()
                    val inspected = BackupArchive.inspect(convertedDirectory, expectedPackage, checkCancelled, currentVersionCode)
                    checkCancelled()
                    Prepared(convertedDirectory, expectedPackage, inspected, ownerDirectory = directory,
                        currentVersionCode = currentVersionCode,
                        convertedFromLegacy = true, warnings = converted.warnings.toList())
                }
            } else {
                val inspected = BackupArchive.inspect(directory, expectedPackage, checkCancelled, currentVersionCode)
                checkCancelled()
                Prepared(directory, expectedPackage, inspected, currentVersionCode = currentVersionCode)
            }
            }
        } catch (e: Exception) {
            try { ownedDirectory?.let { cleanup(it) } } catch (cleanup: Exception) { e.addSuppressed(cleanup) }
            throw e
        }
    }
}
