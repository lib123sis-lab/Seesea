// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Parent references are names for the picker and digests for lookup, never paths or URIs. */
@Serializable
data class BackupParent(val name: String, val sha256: String, val length: Long) {
    fun validate() {
        require(BackupChain.automatic.matches(name) && sha256.matches(Regex("[0-9a-f]{64}")) &&
            length in 1..1056L * 1024 * 1024) { "增量备份索引损坏" }
    }
}

class BackupPrevious(val parent: BackupParent, val manifest: BackupManifest)

internal object BackupChain {
    const val MARKER = "delta.json"
    const val LIMIT = 5
    private const val STAMP = """\d{8}-\d{6}"""
    val automatic = Regex("""fcitx5-auto-($STAMP)(?:-d[1-4]-($STAMP))?\.zip""")
    class Missing(val parent: BackupParent) : Exception("请补选上一级备份 ${parent.name}")

    data class Stored(val name: String, val time: Long, val size: Long, val remove: () -> Unit)

    /** Keep or retire whole generations. A delta can never outlive a pruned dependency. */
    fun prune(items: List<Stored>, cutoff: Long, limit: Int, maxBytes: Long) {
        var count = 0
        var bytes = 0L
        items.filter { automatic.matches(it.name) }.groupBy {
            val stamps = automatic.matchEntire(it.name)!!.groupValues
            stamps[2].ifEmpty { stamps[1] }
        }.values.sortedByDescending { group -> group.maxOf { it.name } }.forEach { group ->
            val size = group.sumOf { it.size.coerceAtLeast(0) }
            if (count > 0 && (group.any { it.time in 1L until cutoff } ||
                    count + group.size > limit || size > maxBytes - bytes)) {
                for (item in group.sortedByDescending { it.name }) {
                    if (runCatching { item.remove() }.isFailure) break
                }
            } else {
                count += group.size
                bytes += size
            }
        }
    }

    fun materialize(directory: File, cache: File, pkg: String, version: Long, depth: Int,
                    lookup: (BackupParent) -> InputStream?, cancel: () -> Unit) {
        val marker = File(directory, MARKER)
        if (!marker.exists()) return
        require(depth in 0 until LIMIT - 1 && marker.isFile && marker.length() in 1..1024)
        val parent = Json.decodeFromString<BackupParent>(marker.readText())
        parent.validate()
        val manifestFile = File(directory, "manifest.json")
        require(manifestFile.isFile && manifestFile.length() in 1..2097152)
        val target = Json.decodeFromString<BackupManifest>(manifestFile.readText())
        BackupSchema.validate(target, pkg, version)
        BackupArchive.checkedArchiveBytes(target.entries.sumOf { it.bytes }, manifestFile.length().toInt())
        val tmp = File.createTempFile("parent-", ".tmp", cache)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            (lookup(parent) ?: throw Missing(parent)).use { input ->
                tmp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(65536)
                    var remaining = parent.length
                    while (remaining > 0) {
                        cancel()
                        val n = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                        if (n <= 0) throw Missing(parent)
                        remaining -= n
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                    if (input.read() != -1 || digest.digest().joinToString("") { "%02x".format(it) } != parent.sha256)
                        throw Missing(parent)
                }
            }
            BackupImportPreparation.prepare(tmp.inputStream(), cache, pkg, checkCancelled = cancel,
                currentVersionCode = version, lookup = lookup, depth = depth + 1).use { session ->
                val prior = session.inspected
                val inherited = prior.manifest.entries.toHashSet()
                // The target manifest is authoritative. Deleted entries are never copied forward.
                for (entry in target.entries) {
                    cancel()
                    val name = BackupSchema.name(entry.root, entry.path)
                    val file = File(directory, name)
                    require(file.canonicalFile == file.absoluteFile &&
                        file.path.startsWith(directory.path + File.separator))
                    if (file.exists()) continue
                    require(entry in inherited) { "增量备份缺失变更文件" }
                    val source = prior.files.getValue(name)
                    val folder = requireNotNull(file.parentFile)
                    check(folder.isDirectory || folder.mkdirs())
                    check(source.renameTo(file))
                }
            }
            check(marker.delete())
        } finally {
            tmp.delete()
        }
    }
}
