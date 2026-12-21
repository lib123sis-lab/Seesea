// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import timber.log.Timber

/** File metadata and read handles only. Never duplicate file contents or store clipboard text. */
object LocalSendTransferLog {
    enum class Status { SUCCESS, FAILED, CANCELLED }

    data class Entry(
        val id: String,
        val batchId: String,
        /** Position inside its send batch, so the UI can keep the picker order. */
        val position: Int,
        val name: String,
        val bytes: Long,
        val status: Status,
        val peerAlias: String,
        val whenMillis: Long,
        val received: Boolean = false,
        val original: String? = null,
        val fingerprint: String? = null,
    )

    private const val DIR_NAME = "localsend"
    private const val LOG_FILE = "transfer-log.json"
    private const val MAX_ENTRIES = 80

    /** Number of newest rows the settings page renders. */
    const val UI_ROWS = MAX_ENTRIES

    private val lock = Any()

    @Volatile var revision = 0L
        private set

    private fun receivedDir(context: Context) = File(context.getExternalFilesDir(null) ?: context.filesDir, "received")

    fun recordReceived(context: Context, batch: String, sender: String, file: File,
                       uri: Uri? = null, size: Long = file.length()) = synchronized(lock) {
        if (!LocalSendSettings.savesHistory(context)) return@synchronized
        val rows = read(context)
        rows.add(0, Entry(UUID.randomUUID().toString(), batch, 0, file.name, size,
            Status.SUCCESS, sender, System.currentTimeMillis(), received = true, original = uri?.toString()))
        write(context, rows.take(MAX_ENTRIES))
    }

    fun fileUri(context: Context, entry: Entry): Uri? {
        if (!entry.received || entry.original != null) return entry.original?.let(Uri::parse)?.takeIf { it.scheme == "content" }
        val root = receivedDir(context).canonicalFile
        val file = File(root, entry.name).canonicalFile
        if (file.parentFile != root || !file.isFile || file.length() != entry.bytes) return null
        return FileProvider.getUriForFile(context, context.packageName + ".clipboard-sync.images", file)
    }

    fun recordSend(
        context: Context,
        peer: LocalSendProtocol.Device,
        files: List<File?>,
        result: LocalSendSender.Result,
        originals: List<Uri> = emptyList(),
    ): List<Entry> = synchronized(lock) {
        if (!LocalSendSettings.savesHistory(context)) return emptyList()
        runCatching {
            val entries = read(context)
            val now = System.currentTimeMillis()
            val outcomes = align(files, result)
            val batchId = UUID.randomUUID().toString()
            val fresh = outcomes.mapIndexed { index, outcome ->
                val file = files.getOrNull(index)
                val id = UUID.randomUUID().toString()
                val status = statusOf(outcome.status)
                val uri = originals.getOrNull(index)?.takeIf { it.scheme == "content" }
                if (uri != null && index < MAX_ENTRIES) runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                Entry(
                    id = id,
                    batchId = batchId,
                    position = index,
                    name = outcome.name.ifBlank { file?.let(LocalSendOutbox::displayName).orEmpty() },
                    bytes = file?.length() ?: 0L,
                    status = status,
                    peerAlias = peer.alias,
                    whenMillis = now,
                    original = uri?.toString(),
                    fingerprint = peer.fingerprint,
                )
            }
            // Newest batch first, but keep the picker order inside the batch.
            entries.addAll(0, fresh)
            write(context, entries.take(MAX_ENTRIES))
            fresh
        }.onFailure {
            Timber.d(it, "localsend transfer log append skipped")
        }.getOrDefault(emptyList())
    }

    /**
     * Newest first, capped at [limit] rows. The batch that straddles the cut is always returned in
     * full: a multi-file send must show every file, never a truncated tail. Corrupt or
     * missing storage reads as empty.
     */
    // Only the bounded, immutable UI snapshot can be read on the main thread.
    // Invalidate before publishing the new revision. Never hold a Context or a View.
    @Volatile private var snapshot: List<Entry>? = null
    internal fun cachedRecent(): List<Entry>? = snapshot
    internal fun warmRecent(context: Context) {
        if (snapshot != null || !LocalSendSettings.allowed(context) || !LocalSendSettings.savesHistory(context)) return
        synchronized(lock) {
            if (snapshot == null) snapshot = readEntries(File(context.filesDir, DIR_NAME)).take(UI_ROWS)
        }
    }

    fun recent(context: Context, limit: Int = UI_ROWS): List<Entry> = synchronized(lock) {
        if (limit <= 0) return emptyList()
        val all = read(context)
        if (all.size <= limit) return all
        val boundaryBatch = all[limit - 1].batchId
        val end = all.indexOfLast { it.batchId == boundaryBatch } + 1
        all.take(end)
    }

    fun clear(context: Context) = synchronized(lock) { write(context, emptyList()) }

    /** Remove only record metadata. */
    fun remove(context: Context, id: String): Boolean = synchronized(lock) {
        val entries = read(context)
        if (!entries.removeAll { it.id == id }) return false
        write(context, entries)
        true
    }

    private fun align(files: List<File?>, result: LocalSendSender.Result): List<LocalSendSender.FileResult> {
        val reported = result.files
        if (reported.size == files.size) return reported
        val reason = result.failure?.message?.takeIf(String::isNotBlank)
        return files.mapIndexed { index, file ->
            val name = file?.let(LocalSendOutbox::displayName) ?: "file-${index + 1}"
            when {
                index < result.sent -> LocalSendSender.FileResult(name, LocalSendSender.FileStatus.SUCCESS)
                result.cancelled -> LocalSendSender.FileResult(
                    name,
                    LocalSendSender.FileStatus.CANCELLED,
                    "cancelled",
                )
                else -> LocalSendSender.FileResult(
                    name,
                    LocalSendSender.FileStatus.FAILED,
                    reason ?: "failed",
                )
            }
        }
    }

    private fun statusOf(status: LocalSendSender.FileStatus): Status = when (status) {
        LocalSendSender.FileStatus.SUCCESS -> Status.SUCCESS
        LocalSendSender.FileStatus.FAILED -> Status.FAILED
        // SKIPPED means the file was never started (cancelled batch or a prepared-but-aborted
        // session); from the user's point of view it is not sent, i.e. cancelled.
        LocalSendSender.FileStatus.CANCELLED, LocalSendSender.FileStatus.SKIPPED -> Status.CANCELLED
    }

    private fun baseDir(context: Context): File = File(context.filesDir, DIR_NAME).apply { mkdirs() }

    private fun read(context: Context): MutableList<Entry> {
        val dir = baseDir(context)
        val legacy = File(dir, "retry")
        runCatching {
            if (legacy.isDirectory && legacy.canonicalFile == File(dir.canonicalFile, "retry")) {
                legacy.deleteRecursively()
            }
        }
        return readEntries(dir)
    }

    private fun readEntries(dir: File): MutableList<Entry> {
        val file = File(dir, LOG_FILE)
        if (!file.isFile) return mutableListOf()
        return runCatching {
            val root = MiniJson.parseObject(file.readText()) ?: return mutableListOf()
            val rows = root["entries"] as? List<*> ?: return mutableListOf()
            rows.mapNotNull { row ->
                @Suppress("UNCHECKED_CAST")
                decode(row as? Map<String, Any?> ?: return@mapNotNull null)
            }.toMutableList()
        }.getOrDefault(mutableListOf())
    }

    private fun write(context: Context, entries: List<Entry>) {
        val dir = baseDir(context)
        val file = File(dir, LOG_FILE)
        val dropped = read(context).mapNotNull { it.original }.toSet() - entries.mapNotNull { it.original }.toSet()
        val root = linkedMapOf<String, Any?>(
            "version" to 1,
            "entries" to entries.map(::encode),
        )
        val text = MiniJson.write(root)
        val tmp = File(dir, "$LOG_FILE.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
        snapshot = null
        revision++
        for (value in dropped) runCatching {
            val uri = Uri.parse(value)
            if (uri.scheme == "content") context.contentResolver.releasePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun encode(entry: Entry): Map<String, Any?> = linkedMapOf(
        "id" to entry.id,
        "batch" to entry.batchId,
        "position" to entry.position,
        "name" to entry.name,
        "bytes" to entry.bytes,
        "status" to entry.status.name.lowercase(),
        "peerAlias" to entry.peerAlias,
        "when" to entry.whenMillis,
        "received" to entry.received,
        "original" to entry.original,
        "fingerprint" to entry.fingerprint,
    )

    private fun decode(row: Map<String, Any?>): Entry? {
        val id = row["id"] as? String ?: return null
        val name = row["name"] as? String ?: return null
        val status = Status.values().firstOrNull {
            it.name.equals(row["status"] as? String, ignoreCase = true)
        } ?: Status.FAILED
        return Entry(
            id = id,
            batchId = row["batch"] as? String ?: id,
            position = (row["position"] as? Number)?.toInt() ?: 0,
            name = name,
            bytes = (row["bytes"] as? Number)?.toLong() ?: 0L,
            status = status,
            peerAlias = row["peerAlias"] as? String ?: "",
            whenMillis = (row["when"] as? Number)?.toLong() ?: 0L,
            received = row["received"] == true,
            original = row["original"] as? String,
            fingerprint = row["fingerprint"] as? String,
        )
    }
}
