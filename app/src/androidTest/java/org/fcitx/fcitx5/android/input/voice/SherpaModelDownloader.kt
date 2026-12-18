/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Test-only network transport for explicit download/rollback tests. The app uses bundled assets. */
internal object SherpaModelDownloader {

    // Domestic mirror first, official Hugging Face as the fallback (see VoiceModelMirrors).
    private const val ATTEMPTS = 2
    private const val MAX_PARTS = 4
    private const val MIN_MULTIPART_BYTES = 1L shl 20

    /** Downloads every file of [language]; [onProgress] receives 0..99 while bytes arrive. */
    suspend fun download(
        context: Context,
        language: String,
        onProgress: (Int) -> Unit
    ) = withContext(Dispatchers.IO) {
        val lang = SherpaVoiceModels.languageOf(language)
        val model = SherpaVoiceModels.model(lang)
        // Keep stage and target on the same filesystem for directory rename and rollback.
        val parent = File(context.filesDir, "voice")
        SherpaIntegrity.staging(parent) { staging ->
            var completed = 0L
            for (file in model.files) {
                val target = File(staging, file.local)
                fetch(model.repository, model.revision, file, target) { written ->
                    val percent = (((completed + written) * 100L) / model.totalBytes).toInt()
                        .coerceIn(0, 99)
                    onProgress(percent)
                }
                completed += target.length()
                currentCoroutineContext().ensureActive()
            }
            currentCoroutineContext().ensureActive()
            SherpaVoiceModels.installGroup(context, lang, staging)
        }
        // 用户要求取消「高精度中文语音」开关：高精度包下载完成即默认启用。删除该包仍会关闭，
        // 崩溃自愈与引擎异常回退也仍然可以把它降级。
        if (VoiceHighAccuracyPolicy.shouldEnableAfterDownload(lang)) {
            VoiceQualityPreferences.enableAfterDownload(context)
        }
        onProgress(100)
        // The voice panel may be alive behind the settings screen; let it re-check the model now.
        VoiceModelEvents.notifyInstalled()
    }

    private suspend fun fetch(
        repository: String,
        revision: String,
        file: SherpaVoiceModels.ModelFile,
        target: File,
        onWritten: (Long) -> Unit
    ) = fetchFromSources(
        VoiceModelMirrors.repositoryUrls(repository, file.remote)
            .map { it.replace("/resolve/main/", "/resolve/$revision/") },
        file, target, onWritten
    )

    internal suspend fun fetchFromSources(
        urls: List<String>, file: SherpaVoiceModels.ModelFile, target: File, onWritten: (Long) -> Unit,
        transport: suspend (String, File, Long, (Long) -> Unit) -> Unit = ::fetchFrom,
    ) {
        try {
            SherpaIntegrity.fetchVerified(
                urls = urls,
                target = target,
                bytes = file.bytes,
                digest = file.sha256,
                attemptsPerUrl = ATTEMPTS,
                onFailure = { url, attempt, error ->
                    Timber.w(error, "voice model download failed (attempt %d): %s", attempt, url)
                },
            ) { url, destination ->
                transport(url, destination, file.bytes, onWritten)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            throw IOException("模型下载失败: ${file.local}", error)
        }
    }

    private suspend fun fetchFrom(url: String, target: File, total: Long, onWritten: (Long) -> Unit) {
        if (total >= MIN_MULTIPART_BYTES && fetchRanged(url, target, total, onWritten)) return
        target.delete()
        fetchSequential(url, target, onWritten)
    }

    /** Returns true when every chunk arrived; false means the server does not support ranges. */
    private suspend fun fetchRanged(
        url: String,
        target: File,
        total: Long,
        onWritten: (Long) -> Unit
    ): Boolean {
        val parts = minOf(
            MAX_PARTS,
            ((total + MIN_MULTIPART_BYTES - 1) / MIN_MULTIPART_BYTES).toInt()
        ).coerceAtLeast(2)
        val chunk = (total + parts - 1) / parts
        val written = AtomicLong()
        val rangesSupported = AtomicBoolean(true)
        RandomAccessFile(target, "rw").use { it.setLength(total) }
        return try {
            coroutineScope {
                (0 until parts).map { index ->
                    async(Dispatchers.IO) {
                        val start = index * chunk
                        val end = minOf(total - 1, start + chunk - 1)
                        downloadRange(url, target, start, end, written, onWritten, rangesSupported)
                    }
                }.awaitAll()
            }
            rangesSupported.get() && target.length() == total
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Timber.w(error, "parallel voice model download failed, falling back: %s", url)
            false
        }
    }

    private suspend fun downloadRange(
        url: String,
        target: File,
        start: Long,
        end: Long,
        written: AtomicLong,
        onWritten: (Long) -> Unit,
        rangesSupported: AtomicBoolean
    ) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("User-Agent", "PenguinVoiceModel/1.0")
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("Range", "bytes=$start-$end")
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_PARTIAL) {
                rangesSupported.set(false)
                throw IOException("range request rejected: HTTP $code")
            }
            RandomAccessFile(target, "rw").use { file ->
                file.seek(start)
                connection.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var position = start
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read.toLong() > end + 1 - position) throw IOException("oversized range response")
                        file.write(buffer, 0, read)
                        position += read
                        onWritten(written.addAndGet(read.toLong()))
                    }
                    if (position != end + 1) throw IOException("short range response")
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun fetchSequential(url: String, target: File, onWritten: (Long) -> Unit) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("User-Agent", "PenguinVoiceModel/1.0")
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            var written = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        onWritten(written)
                    }
                }
            }
            if (written <= 0L) throw IOException("空响应")
        } finally {
            connection.disconnect()
        }
    }
}
