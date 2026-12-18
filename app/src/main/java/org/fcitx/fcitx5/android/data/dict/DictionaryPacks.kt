// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.dict

import android.content.Context
import java.io.File
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import java.util.UUID

/** Immutable blobs + an atomically replaced active list. No dictionary I/O on key callbacks. */
object DictionaryPacks {
    private const val MAX_PACKS = 128
    private const val MAX_TOTAL = 512L * 1024 * 1024
    private val filename = Regex("[0-9a-f]{32}\\.dpack")
    private fun root(context: Context) = File(context.filesDir, "dict-packs").apply { mkdirs() }
    private fun unique(dir: File) = File(dir, UUID.randomUUID().toString().replace("-", "") + ".dpack")

    @Volatile private var snapshot: List<DictionaryPack>? = null
    internal val current get() = snapshot.orEmpty()

    // Indexed packs include both the pinyin and nine-key posting tables. The
    // installed and portable limits must agree, independently of the source cap.
    internal fun validateSizes(sizes: List<Long>) {
        require(sizes.size <= MAX_PACKS && sizes.all { it in 1L..DictionaryPack.MAX_BYTES.toLong() })
        require(sizes.sum() <= MAX_TOTAL)
    }

    private fun checkQuota(files: List<File>) = validateSizes(files.map { it.length() })

    internal fun activeFiles(dir: File): List<File> {
        val manifest = File(dir, "active")
        if (!manifest.isFile) return emptyList()
        require(manifest.length() <= MAX_PACKS * 48L)
        val files = manifest.readLines().map { name ->
            require(filename.matches(name))
            File(dir, name).also { require(it.isFile) }
        }
        checkQuota(files)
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
        return current.map { it.batch }
    }

    private fun publish(dir: File, files: List<File>, packs: List<DictionaryPack>) {
        checkQuota(files)
        val manifest = File.createTempFile("active-", ".tmp", dir)
        try {
            manifest.outputStream().use { stream ->
                stream.write(files.joinToString("\n") { it.name }.toByteArray())
                stream.fd.sync()
            }
            val active = File(dir, "active")
            if (!manifest.renameTo(active)) {
                // File.renameTo cannot replace an existing manifest on Windows JVMs.
                check(File.separatorChar == '\\' || android.os.Build.VERSION.SDK_INT >= 26)
                java.nio.file.Files.move(manifest.toPath(), active.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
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
        require(old.size < MAX_PACKS)
        val target = unique(dir)
        var saved = false
        try {
            val summary = DictionaryPack.build(target, name, produce)
            checkCancelled()
            if (summary.accepted > 0) {
                val pack = DictionaryPack.open(target, verify = false)
                publish(dir, listOf(target) + old, listOf(pack) + current)
                saved = true
            }
            return summary
        } finally {
            if (!saved) target.delete()
        }
    }

    @Synchronized
    internal fun remove(context: Context, id: String) = PersonalRestoreWriteGate.APP.withWriter {
        load(context)
        val dir = root(context)
        val files = activeFiles(dir)
        require(files.any { it.nameWithoutExtension == id })
        publish(dir, files.filterNot { it.nameWithoutExtension == id }, current.filterNot { it.batch.id == id })
    }

    @Synchronized
    fun restoreBackup(context: Context, files: List<File>) = restore(root(context), files)

    @Synchronized
    internal fun restore(dir: File, files: List<File>) {
        checkQuota(files)
        val pending = ArrayList<File>()
        try {
            val packs = files.map { source ->
                val target = unique(dir)
                pending.add(target)
                source.inputStream().use { DictionaryFormats.copyLimited(it, target, DictionaryPack.MAX_BYTES) }
                DictionaryPack.open(target, verify = true)
            }
            publish(dir, pending, packs)
        } catch (failure: Throwable) {
            pending.forEach { it.delete() }
            throw failure
        }
    }
}
