// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.dict

import android.content.Context
import java.io.File
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import java.util.UUID

/** Immutable blobs + an atomically replaced active list. No dictionary I/O on key callbacks. */
object DictionaryPacks {
    private val filename = Regex("[0-9a-f]{32}\\.dpack")
    private fun root(context: Context) = File(context.filesDir, "dict-packs").apply { mkdirs() }
    private fun unique(dir: File) = File(dir, UUID.randomUUID().toString().replace("-", "") + ".dpack")

    @Volatile private var snapshot: List<DictionaryPack>? = null
    internal val current get() = snapshot.orEmpty()

    // SPD1 uses signed 32-bit offsets within each mapped segment.
    internal fun validateSizes(sizes: List<Long>) {
        require(sizes.all { it in 1L..Int.MAX_VALUE.toLong() })
    }

    private fun checkSegments(files: List<File>) = validateSizes(files.map { it.length() })

    internal fun activeFiles(dir: File): List<File> {
        val manifest = File(dir, "active")
        if (!manifest.isFile) return emptyList()
        val files = manifest.readLines().map { name ->
            require(filename.matches(name))
            File(dir, name).also { require(it.isFile) }
        }
        checkSegments(files)
        return files
    }

    @Synchronized
    fun backupFiles(context: Context): List<File> = activeFiles(root(context))

    fun validateBackup(file: File) {
        DictionaryPack.open(file, verify = true)
    }

    @Synchronized
    fun load(context: Context) {
        if (snapshot == null) snapshot = backupFiles(context).map { DictionaryPack.open(it, verify = false) }
    }

    @Synchronized
    fun batches(context: Context): List<UserDictBatch> {
        load(context)
        return current.map { it.batch }.groupBy { it.name to it.createdAt }.values.map { parts ->
            parts.first().copy(count = parts.sumOf { it.count })
        }
    }

    private fun publish(dir: File, files: List<File>, packs: List<DictionaryPack>) {
        checkSegments(files)
        val manifest = File.createTempFile("active-", ".tmp", dir)
        try {
            manifest.outputStream().use { stream ->
                stream.write(files.joinToString("\n") { it.name }.toByteArray())
                stream.fd.sync()
            }
            val active = File(dir, "active")
            if (!manifest.renameTo(active)) {
                // File.renameTo cannot replace an existing manifest on Windows JVMs.
                if (supportsDictionaryNio()) {
                    java.nio.file.Files.move(manifest.toPath(), active.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                } else error("词库清单写入失败，原清单已保留")
            }
            snapshot = packs
        } finally {
            runCatching { manifest.delete() }
        }
        runCatching {
            val keep = files.toHashSet()
            dir.listFiles()?.forEach { if (it !in keep && filename.matches(it.name)) it.delete() }
        }
    }

    @Synchronized
    internal fun install(context: Context, name: String, checkCancelled: () -> Unit = {},
                         produce: ((UserDictEntry) -> Unit) -> Unit): DictionaryPack.Summary =
        PersonalRestoreWriteGate.APP.withWriter { installLocked(context, name, checkCancelled, produce) }

    private fun installLocked(context: Context, name: String, checkCancelled: () -> Unit,
                              produce: ((UserDictEntry) -> Unit) -> Unit): DictionaryPack.Summary {
        checkCancelled()
        load(context)
        val dir = root(context)
        val old = activeFiles(dir)
        val pending = ArrayList<File>()
        val parts = ArrayList<DictionaryPack>()
        val stamp = maxOf(System.currentTimeMillis(), (current.firstOrNull()?.batch?.createdAt ?: 0L) + 1)
        var saved = false
        try {
            val summary = DictionarySegments.write(dir, name, stamp, checkCancelled, produce) { target ->
                pending.add(target)
            }
            for (file in pending) {
                checkCancelled()
                parts.add(DictionaryPack.open(file, verify = false))
            }
            checkCancelled()
            if (parts.isNotEmpty()) {
                publish(dir, pending + old, parts + current)
                saved = true
            }
            return summary
        } finally {
            if (!saved) pending.forEach { it.delete() }
        }
    }

    @Synchronized
    internal fun remove(context: Context, id: String) = PersonalRestoreWriteGate.APP.withWriter {
        load(context)
        val dir = root(context)
        val files = activeFiles(dir)
        val selected = current.first { it.batch.id == id }.batch
        val removed = current.map { it.batch }.filter {
            it.name == selected.name && it.createdAt == selected.createdAt
        }.mapTo(HashSet()) { it.id }
        publish(dir, files.filterNot { it.nameWithoutExtension in removed }, current.filterNot { it.batch.id in removed })
    }

    @Synchronized
    fun restoreBackup(context: Context, files: List<File>) = restore(root(context), files)

    @Synchronized
    internal fun restore(dir: File, files: List<File>) {
        checkSegments(files)
        val pending = ArrayList<File>()
        try {
            val packs = files.map { source ->
                val target = unique(dir)
                pending.add(target)
                source.inputStream().use { DictionaryFormats.copyLimited(it, target) }
                DictionaryPack.open(target, verify = true)
            }
            publish(dir, pending, packs)
        } catch (failure: Throwable) {
            pending.forEach { it.delete() }
            throw failure
        }
    }
}
