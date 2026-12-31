// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.translation.HyQuality
import org.fcitx.fcitx5.android.data.translation.HyPrompt
import org.fcitx.fcitx5.android.input.handwriting.offline.PhotoRecognizer
import java.io.File

/** The external camera can write only the capture URI. No photo enters the
 * clipboard until the last translated line has been rendered successfully. */
internal class PhotoTranslation(
    private val host: Fragment,
    private val direction: () -> Pair<Int,Int>,
    private val onStart: () -> Unit,
    private val onRead: (String) -> Unit,
    private val onFinish: (String?) -> Unit
) {
    private var pending: File? = null
    private var task: Job? = null
    val busy get() = task?.isActive == true
    private class Problem(val messageId: Int) : Exception()

    private val picture = host.registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = pending ?: return@registerForActivityResult
        pending = null
        if (!ok || host.view == null || file.length() == 0L) {
            file.delete()
            if (ok) notice(R.string.hy_camera_error)
        } else process(file)
    }

    private val permission = host.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it && host.view != null) capture() else if (!it) notice(R.string.hy_camera_denied)
    }

    private fun notice(id: Int) {
        host.context?.let { Toast.makeText(it, id, Toast.LENGTH_SHORT).show() }
    }

    private fun folder() = File(host.requireContext().cacheDir, "translate-camera")

    fun save(out: Bundle) { pending?.let { out.putString("hy.capture", it.name) } }
    fun restore(saved: Bundle?) {
        val savedName = saved?.getString("hy.capture") ?: return
        if (Regex("shot-[0-9]+[.]jpg").matches(savedName)) pending = File(folder(), savedName)
    }

    fun capture() {
        if (busy || pending != null) return
        val context = host.requireContext()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.CAMERA)
            return
        }
        try {
            val dir = folder().apply { mkdirs() }
            val stale = System.currentTimeMillis() - 86_400_000
            dir.listFiles()?.filter { it.lastModified() < stale }?.forEach { it.delete() }
            val file = File.createTempFile("shot-", ".jpg", dir)
            pending = file
            picture.launch(FileProvider.getUriForFile(context, context.packageName + ".clipboard-sync.images", file))
        } catch (_: Exception) {
            pending?.delete()
            pending = null
            notice(R.string.hy_camera_error)
        }
    }

    // One bound service for the whole photo. Only one line is outstanding, and
    // repeated labels use the same checked answer even after the client cache fills.
    private suspend fun translate(
        context: Context, regions: List<PhotoText.Read>, from: Int, to: Int
    ): List<String> {
        val answers = mutableMapOf<String, String>()
        lateinit var result: CompletableDeferred<String>
        val client = TranslationClient(context) { answer, error ->
            if (answer.isNullOrBlank()) {
                result.completeExceptionally(Problem(if (error == 0) R.string.hy_error else error))
            } else result.complete(answer)
        }
        suspend fun request(text: String): String {
            currentCoroutineContext().ensureActive()
            result = CompletableDeferred()
            client.request(from, to, text)
            return result.await()
        }
        return try {
            val output = ArrayList<String>(regions.size)
            val tag = HyPrompt.languages[to]
            val source = HyPrompt.languages.getOrNull(from)
            val fixed = regions.map { PhotoText.localLabel(it.text, source, tag) }
            while (output.size < regions.size) {
                val pos = output.size
                val local = fixed[pos]
                if (local != null) {
                    output.add(local)
                    continue
                }
                val limit = if (from == to) 1 else PhotoText.groupSize(regions, pos)
                val count = (1 until limit).firstOrNull { fixed[pos + it] != null } ?: limit
                val labels = regions.subList(pos, pos + count).map { it.text }
                // Keep the context of a sign. If the translator changed the
                // delimiter or dropped a label, discard the ambiguous grouping.
                val together = if (count > 1) {
                    val combined = labels.joinToString(" / ")
                    try {
                        PhotoText.splitLabels(request(combined), count)?.takeIf { parts ->
                            labels.indices.all { HyQuality.accept(labels[it], parts[it], tag) }
                        }
                    } catch (e: Problem) {
                        if (e.messageId != R.string.hy_error) throw e
                        null
                    }
                } else null
                if (together != null) output.addAll(together)
                else for (label in labels) output.add(answers.getOrPut(label) { request(label) })
            }
            output
        } finally {
            client.close()
        }
    }

    private fun process(file: File) {
        val context = host.requireContext().applicationContext
        val (from,to) = direction()
        onStart()
        task = host.viewLifecycleOwner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            var output: String? = null
            var message = R.string.hy_photo_error
            var image: android.graphics.Bitmap? = null
            try {
                val regions = withContext(Dispatchers.IO) {
                    val bitmap = try { PhotoImage.load(file) } finally { file.delete() }
                    image = bitmap
                    PhotoRecognizer(context.assets).read(bitmap)
                }
                if (regions.isEmpty()) throw Problem(R.string.hy_photo_empty)
                val text = regions.joinToString("\n") { it.text }
                if (text.length > HyPrompt.DOCUMENT_LIMIT) throw Problem(R.string.hy_too_long)
                onRead(text)
                val rendered = withTimeoutOrNull(240_000L) { translate(context, regions, from, to) }
                    ?: throw Problem(R.string.hy_error)
                output = rendered.joinToString("\n")
                val saved = withContext(Dispatchers.IO) {
                    val png = File.createTempFile("translated-", ".png", file.parentFile)
                    try {
                        PhotoImage.render(requireNotNull(image), regions, rendered, png)
                        ensureActive()
                        ClipboardManager.rememberSticker(png)
                    } finally {
                        png.delete()
                    }
                }
                message = if (saved) R.string.hy_photo_saved else R.string.hy_photo_unsaved
            } catch (e: CancellationException) {
                throw e
            } catch (e: Problem) {
                message = e.messageId
            } catch (_: Exception) {
                message = R.string.hy_photo_error
            } catch (_: LinkageError) {
                message = R.string.hy_photo_error
            } catch (_: OutOfMemoryError) {
                message = R.string.hy_photo_error
            } finally {
                image?.recycle()
                file.delete()
            }
            ensureActive()
            task = null
            onFinish(output)
            notice(message)
        }.also { it.start() }
    }

    fun cancel() {
        task?.cancel()
        task = null
    }
}

