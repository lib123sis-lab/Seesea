// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import timber.log.Timber

/** Sends a set of files to one LocalSend peer, following the prepare-upload/upload handshake. */
object LocalSendSender {
    enum class FileStatus { SUCCESS, FAILED, CANCELLED, SKIPPED }

    /** One file's outcome: the receiver-visible name, its status and an optional short reason. */
    data class FileResult(
        val name: String,
        val status: FileStatus,
        val reason: String? = null,
    )

    data class Result(
        val sent: Int,
        val failed: Int,
        val cancelled: Boolean,
        val failure: Throwable? = null,
    ) {
        /**
         * One outcome per input file, in input order. A body property (not a constructor
         * parameter) so existing callers and equality checks that only know the counters keep
         * working; the send path fills it as soon as it has a concrete outcome.
         */
        var files: List<FileResult> = emptyList()
            internal set
    }

    private fun sha256Of(file: File, isCancelled: () -> Boolean): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                if (isCancelled()) return null
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return LocalSendFingerprint.hex(digest.digest())
    }

    // Receivers bound a prepare message and a single session. Split on bytes, never
    // on a file count, and keep the original indices for progress and history.
    internal fun sessions(files: List<File>): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        var start = 0
        var bytes = 0L
        var metadata = 0L
        files.forEachIndexed { index, file ->
            val length = file.length()
            val cost = 512L + 6L * file.name.length
            if (index > start && (length > LocalSendProtocol.SESSION_BYTES - bytes ||
                    metadata + cost > 4_000_000L)) {
                ranges.add(start until index)
                start = index
                bytes = 0
                metadata = 0
            }
            bytes += length
            metadata += cost
        }
        if (files.isNotEmpty()) ranges.add(start until files.size)
        return ranges
    }

    fun send(
        peer: LocalSendProtocol.Device,
        self: LocalSendProtocol.Device,
        files: List<File>,
        onProgress: (fileIndex: Int, sentBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> },
        isCancelled: () -> Boolean = { false },
        identity: SelfSignedCertificate.Identity? = null,
        textPreview: String? = null,
        connections: LocalSendConnections? = null,
        onAwaitingApproval: () -> Unit = {},
        resumeSecret: String? = null,
    ): Result {
        require(files.isNotEmpty()) { "no files to send" }
        val ranges = sessions(files)
        if (ranges.size == 1) return sendSession(peer, self, files, onProgress, isCancelled,
            identity, textPreview, connections, onAwaitingApproval, resumeSecret)
        val all = ArrayList<FileResult>()
        var failure: Throwable? = null
        var cancelled = false
        for (range in ranges) {
            if (isCancelled()) { cancelled = true; break }
            val result = try {
                sendSession(peer, self, files.subList(range.first, range.last + 1),
                    { i, done, total -> onProgress(range.first + i, done, total) },
                    isCancelled, identity, textPreview, connections, onAwaitingApproval, resumeSecret)
            } catch (error: IOException) {
                failure = error
                break
            }
            all.addAll(result.files)
            failure = failure ?: result.failure
            if (result.cancelled) { cancelled = true; break }
        }
        val sent = all.count { it.status == FileStatus.SUCCESS }
        while (all.size < files.size) {
            all.add(FileResult(LocalSendPayload.displayName(files[all.size]),
                if (cancelled) FileStatus.CANCELLED else FileStatus.SKIPPED, failure?.message))
        }
        return Result(sent, if (cancelled) all.count { it.status == FileStatus.FAILED } else files.size - sent,
            cancelled, failure).also { it.files = all }
    }

    private fun sendSession(
        peer: LocalSendProtocol.Device,
        self: LocalSendProtocol.Device,
        files: List<File>,
        onProgress: (fileIndex: Int, sentBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> },
        isCancelled: () -> Boolean = { false },
        identity: SelfSignedCertificate.Identity? = null,
        textPreview: String? = null,
        connections: LocalSendConnections? = null,
        onAwaitingApproval: () -> Unit = {},
        resumeSecret: String? = null,
    ): Result {
        require(files.isNotEmpty()) { "no files to send" }
        val names = files.map(LocalSendPayload::displayName)
        val outcomes = names.map { FileResult(it, FileStatus.SKIPPED, "not started") }.toMutableList()

        fun finish(sent: Int, failed: Int, cancelled: Boolean, failure: Throwable?): Result {
            val failedDetails = outcomes.filter { it.status == FileStatus.FAILED }
                .joinToString("\n") { "${it.name}: ${it.reason ?: "failed"}" }
            // The settings feedback dialog prints the cause messages, so a per-file summary here
            // makes every failed file visible without changing that UI in this round.
            val finalFailure = if (failedDetails.isBlank()) failure else IOException(failedDetails, failure)
            Timber.d(
                "localsend send summary total=%d success=%d failed=%d cancelled=%d",
                outcomes.size, sent, failed, outcomes.count { it.status == FileStatus.CANCELLED }
            )
            return Result(sent, failed, cancelled, finalFailure).also { it.files = outcomes.toList() }
        }

        fun cancel(index: Int, sent: Int = 0, failed: Int = 0, cause: Throwable? = null): Result {
            for (i in index until outcomes.size) {
                if (outcomes[i].status == FileStatus.SKIPPED)
                    outcomes[i] = FileResult(names[i], FileStatus.CANCELLED)
            }
            return finish(sent, failed, cancelled = true, failure = cause)
        }

        val client = LocalSendClient(peer.host, peer.port, peer.protocol, peer.fingerprint, identity, connections)
        var failed = 0
        var failure: Throwable? = null
        // Cache eviction can remove a single staged document between selection and hashing.
        // Keep the original indices so progress and outcomes still address the picker rows.
        val entries = files.mapIndexed { index, file ->
            val id = "file-$index"
            val digest = try {
                if (textPreview != null) null else sha256Of(file, isCancelled) ?: return cancel(0, failed = failed)
            } catch (error: IOException) {
                if (isCancelled()) return cancel(0, failed = failed)
                failed++
                if (failure == null) failure = error
                outcomes[index] = FileResult(names[index], FileStatus.FAILED, error.message)
                return@mapIndexed null
            }
            LocalSendProtocol.FileEntry(
                id = id,
                fileName = names[index],
                size = file.length(),
                fileType = if (textPreview != null) "text/plain" else "application/octet-stream",
                sha256 = digest,
                resumeKey = if (digest != null && resumeSecret != null && file.length() >= LocalSendCheckpoint.MIN_BYTES)
                    LocalSendCheckpoint.capability(resumeSecret, peer.fingerprint, digest) else null,
                path = file.absolutePath,
                preview = textPreview,
            )
        }
        if (isCancelled()) return cancel(0, failed = failed)
        if (failed == files.size) return finish(0, failed, cancelled = false, failure = failure)
        val request = LocalSendProtocol.PrepareUploadRequest(self, entries.filterNotNull().associateBy { it.id })
        val response = try {
            onAwaitingApproval()
            client.prepareUpload(request)
        } catch (e: Exception) {
            if (isCancelled()) return cancel(0, failed = failed)
            throw e
        }
        if (response.completedWithoutUpload) {
            outcomes.indices.forEach { outcomes[it] = FileResult(names[it], FileStatus.SUCCESS) }
            return finish(files.size, 0, cancelled = false, failure = null)
        }
        fun cancelApproved(index: Int, sent: Int): Result {
            // Best effort only. An unavailable receiver must not turn cancellation into a retry.
            runCatching { client.cancelUpload(response.sessionId) }
            return cancel(index, sent, failed, failure)
        }
        var sent = 0
        entries.forEachIndexed { index, entry ->
            if (entry == null) return@forEachIndexed
            if (isCancelled()) return cancelApproved(index, sent)
            val id = entry.id
            val token = response.fileTokens[id]
            val file = entry.path?.let(::File)
            if (token.isNullOrBlank() || file == null || !file.exists()) {
                val reason = when {
                    token.isNullOrBlank() -> "peer did not return an upload token"
                    else -> "file disappeared before upload"
                }
                failed++
                outcomes[index] = FileResult(names[index], FileStatus.FAILED, reason)
                return@forEachIndexed
            }
            runCatching {
                val checkpoint = response.checkpoints[id]
                val start = if (entry.resumeKey != null && response.supportsResume && checkpoint != null &&
                    checkpoint.first in 1 until entry.size &&
                    LocalSendCheckpoint.prefix(file, checkpoint.first, isCancelled) == checkpoint.second)
                    checkpoint.first else 0L
                if (isCancelled()) throw IOException("Transfer stopped")
                client.uploadApproved(response.sessionId, id, token, file,
                    response.supportsResume && entry.sha256 != null && entry.size >= LocalSendCheckpoint.MIN_BYTES, isCancelled, start) { bytes ->
                    if (isCancelled()) throw IOException("Transfer stopped")
                    onProgress(index, bytes, entry.size)
                }
            }.onSuccess {
                sent++
                outcomes[index] = FileResult(names[index], FileStatus.SUCCESS)
            }.onFailure { error ->
                if (isCancelled()) return cancelApproved(index, sent)
                failed++
                outcomes[index] = FileResult(
                    names[index],
                    FileStatus.FAILED,
                    error.message?.takeIf { it.isNotBlank() } ?: error::class.simpleName,
                )
                if (failure == null) failure = error
            }
        }
        return finish(sent, failed, cancelled = false, failure = failure)
    }

    fun newSessionFileId(): String = UUID.randomUUID().toString()
}
