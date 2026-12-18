// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/**
 * Helpers for the cache copies staged by the document picker.
 *
 * The picker hands us a `content://` URI, so the send path first copies it to the app cache as
 * `send-<epoch millis>-<display name>`. That prefix must never reach the receiver: the user picked
 * a file with a real name. The same prefix is the ownership marker for cleanup, which means only
 * these staged copies are ever deleted — a user file that happens to be called `send-...` is not
 * touched unless its parent is the app cache directory.
 */
object LocalSendOutbox {
    private const val STALE_AFTER_MS = 6L * 60 * 60 * 1000

    internal data class Pick(val name: String, val file: File?)

    internal class Selection(val picks: List<Pick>, private val error: String) {
        val files = picks.mapNotNull { it.file }
        val positions = picks.indices.filter { picks[it].file != null }

        /** Preserve picker order, including items for which no readable bytes were available. */
        fun merge(sent: LocalSendSender.Result): LocalSendSender.Result {
            if (files.size == picks.size) return sent
            val details = sent.files.iterator()
            val rows = picks.map { pick ->
                if (pick.file == null) LocalSendSender.FileResult(pick.name, LocalSendSender.FileStatus.FAILED, error)
                else details.next()
            }
            val missing = picks.filter { it.file == null }
            val reason = missing.joinToString("\n") { "${it.name}: $error" }
            return LocalSendSender.Result(sent.sent, sent.failed + missing.size, sent.cancelled,
                java.io.IOException(reason, sent.failure)).also { it.files = rows }
        }
    }

    internal fun stage(context: Context, uris: List<Uri>, cancelled: () -> Boolean = { false }) = Selection(
        uris.mapIndexed { index, uri ->
            if (cancelled()) return@mapIndexed Pick("file-${index + 1}", null)
            val resolver = context.contentResolver
            val name = resolveName(resolver, uri, index)
            Pick(name, copyToCache(resolver, context.cacheDir, uri, name, cancelled))
        },
        context.getString(org.fcitx.fcitx5.android.R.string.i18n_link_reselect_file)
    )

    /** Use the same filename for the share preview, picker, transfer and history. */
    internal fun resolveName(resolver: ContentResolver, uri: Uri, index: Int): String {
        val display = if (uri.scheme == "file") uri.lastPathSegment else runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        val name = display.orEmpty().replace('/', '_').replace('\\', '_')
            .replace('\n', '_').replace('\r', '_').trim().trimEnd('.')
            .ifBlank { "file-${index + 1}" }
        val extension = name.substringAfterLast('.', "").takeIf { it.length in 1..12 }
            ?: runCatching {
                android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(resolver.getType(uri))
            }.getOrNull()
        val suffix = extension?.let { ".$it" }.orEmpty()
        // Reserve room for the staging prefix on filesystems with a 255-byte name limit.
        var stem = name.removeSuffix(suffix).take(220)
        while (stem.toByteArray().size > 220 - suffix.toByteArray().size) stem = stem.dropLast(1)
        return stem.trimEnd { it.isHighSurrogate() } + suffix
    }

    /** Reserve a distinct file even for two same-name picker results in the same millisecond. */
    private fun copyToCache(resolver: ContentResolver, cacheDir: File, uri: Uri, name: String, cancelled: () -> Boolean): File? = runCatching {
        var stamp = System.currentTimeMillis()
        resolver.openInputStream(uri)?.use { input ->
            var target: File
            do {
                target = File(cacheDir, "send-${stamp++}-$name")
            } while (!target.createNewFile())
            try {
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled()) throw java.io.InterruptedIOException()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
                target
            } catch (error: Throwable) {
                target.delete()
                throw error
            }
        }
    }.getOrNull()

    fun displayName(file: File): String = LocalSendPayload.displayName(file)

    /** Delete the staged copies from this batch; anything not owned by the outbox is left alone. */
    fun cleanup(context: Context, files: List<File>) {
        val cache = context.cacheDir
        files.forEach { file ->
            if (isStaged(file, cache)) runCatching { file.delete() }
        }
    }

    /** True when [file] is one of the cache copies owned by the picker hand-off. */
    fun isStagedCopy(context: Context, file: File): Boolean = isStaged(file, context.cacheDir)

    /** Remove staged copies left behind by an earlier crash or a cancelled picker flow. */
    fun sweep(context: Context, now: Long = System.currentTimeMillis()) {
        val cache = context.cacheDir
        cache.listFiles()?.forEach { file ->
            if (isStaged(file, cache) && now - file.lastModified() > STALE_AFTER_MS) {
                runCatching { file.delete() }
            }
        }
    }

    private fun isStaged(file: File, cache: File): Boolean =
        file.isFile && LocalSendPayload.hasStagingPrefix(file) &&
            file.parentFile?.absolutePath == cache.absolutePath
}
