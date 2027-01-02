// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.app.Dialog
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.translation.HyPrompt
import org.fcitx.fcitx5.android.input.handwriting.offline.PhotoRecognizer
import java.io.File

/** The external camera can write only the capture URI. No photo enters the
 * clipboard until the last translated line has been rendered successfully. */
internal class PhotoTranslation(
    private val host: Fragment,
    private val direction: () -> Pair<Int,Int>,
    private val onStart: () -> Unit
) {
    private val session by lazy { ViewModelProvider(host)[PhotoSession::class.java] }
    private var pending: File? = null
    private var preview: Preview? = null

    private class Preview(ctx: Context) : Dialog(ctx, android.R.style.Theme_Material_NoActionBar) {
        private val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        private val busy = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
        }
        init {
            setContentView(FrameLayout(ctx).apply {
                setBackgroundColor(android.graphics.Color.BLACK)
                addView(image, -1, -1)
                addView(busy, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            })
        }

        fun display(frame: PhotoSession.Frame) {
            image.setImageBitmap(frame.image)
            image.contentDescription = frame.description.ifBlank { context.getString(R.string.hy_busy) }
            busy.visibility = if (frame.loading) View.VISIBLE else View.GONE
            if (!isShowing) show()
        }
    }

    fun attach() {
        session.frame.observe(host.viewLifecycleOwner) { frame ->
            if (frame == null) {
                dismiss()
            } else {
                val panel = preview ?: Preview(host.requireContext()).also { dialog ->
                    preview = dialog
                    dialog.setOnCancelListener { if (preview === it) session.cancel() }
                }
                panel.display(frame)
            }
        }
    }
    private fun dismiss() {
        preview?.setOnCancelListener(null)
        preview?.dismiss()
        preview = null
    }

    fun detach() {
        dismiss()
        if (host.activity?.isChangingConfigurations != true) session.cancel()
    }

    fun cancel() = session.cancel()
    private val picture = host.registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = pending ?: return@registerForActivityResult
        pending = null
        if (!ok || host.view == null || file.length() == 0L) {
            file.delete()
            if (ok) notice(R.string.hy_camera_error)
        } else {
            onStart()
            val (from, to) = direction()
            session.process(host.requireContext().applicationContext, file, from, to)
        }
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
        if (session.frame.value != null || pending != null) return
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

}

/** Keeps the frame and worker across rotation, without retaining the old window or editor. */
internal class PhotoSession : ViewModel() {
    data class Frame(val image: Bitmap?, val description: String = "", val loading: Boolean = true)
    val frame = MutableLiveData<Frame?>()
    private var task: Job? = null
    private class Problem(val messageId: Int) : Exception()

    // Sequential requests keep a single service binding and a single decoder context.
    private suspend fun translate(
        context: Context, regions: List<PhotoText.Read>, from: Int, to: Int,
        progress: suspend (List<String?>) -> Unit
    ): List<String> {
        lateinit var result: CompletableDeferred<String>
        val client = TranslationClient(context) { answer, error ->
            if (answer.isNullOrBlank()) {
                result.completeExceptionally(Problem(if (error == 0) R.string.hy_error else error))
            } else result.complete(answer)
        }
        val target = HyPrompt.languages[to]
        return try {
            PhotoText.resolve(regions, HyPrompt.languages.getOrNull(from), target, progress) { text, batch ->
                currentCoroutineContext().ensureActive()
                result = CompletableDeferred()
                client.request(from, to, text)
                try {
                    result.await()
                } catch (e: Problem) {
                    if (!batch || e.messageId != R.string.hy_error) throw e
                    null
                }
            }
        } finally {
            client.close()
        }
    }

    private suspend fun save(image: Bitmap, file: File): Boolean = withContext(Dispatchers.IO) {
        val png = File.createTempFile("translated-", ".png", file.parentFile)
        try {
            PhotoImage.save(image, png)
            ensureActive()
            ClipboardManager.rememberSticker(png)
        } finally {
            png.delete()
        }
    }

    fun process(context: Context, file: File, from: Int, to: Int) {
        cancel()
        frame.value = Frame(null)
        task = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var message = R.string.hy_photo_error
            try {
                val image = withContext(Dispatchers.IO) { PhotoImage.load(file) }
                frame.value = Frame(image)
                val regions = withContext(Dispatchers.Default) {
                    file.delete()
                    PhotoRecognizer(context.assets).read(image)
                }
                if (regions.none { PhotoText.needsTranslation(it.text) }) throw Problem(R.string.hy_photo_empty)
                if (regions.sumOf { if (it.text.isEmpty()) 0 else it.text.length + 1 } - 1 > HyPrompt.DOCUMENT_LIMIT)
                    throw Problem(R.string.hy_too_long)
                suspend fun show(labels: List<String?>, loading: Boolean): Bitmap {
                    val annotated = withContext(Dispatchers.Default) { PhotoImage.annotate(image, regions, labels) }
                    val description = regions.indices.filter { regions[it].text.isNotEmpty() }.joinToString("\n") { index ->
                        val original = regions[index].text
                        val label = labels[index]
                        if (label == null || original == label) original else "$original · $label"
                    }
                    frame.value = Frame(annotated, description, loading)
                    return annotated
                }
                var nextFrame = 0L
                val translated = withTimeoutOrNull(240_000L) {
                    translate(context, regions, from, to) { partial ->
                        if (SystemClock.uptimeMillis() >= nextFrame) {
                            show(partial, true)
                            nextFrame = SystemClock.uptimeMillis() + 700L
                        }
                    }
                } ?: throw Problem(R.string.hy_error)
                val final = show(translated, false)
                message = R.string.hy_photo_unsaved
                if (save(final, file)) message = R.string.hy_photo_saved
            } catch (e: CancellationException) {
                throw e
            } catch (e: Problem) {
                message = e.messageId
            } catch (_: Exception) {
                // A failed clipboard write still leaves the completed photo visible.
            } catch (_: LinkageError) {
                message = R.string.hy_photo_error
            } catch (_: OutOfMemoryError) {
                message = R.string.hy_photo_error
            } finally {
                file.delete()
            }
            ensureActive()
            if (frame.value?.loading == true) frame.value = null
            task = null
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }.also { it.start() }
    }

    fun cancel() {
        task?.cancel()
        task = null
        frame.value = null
    }
}
