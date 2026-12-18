// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.system.Os
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

/** Local, optional image; input text and clipboard contents are never involved. */
object CandidateBarBackgroundStore {
    private val imageChanges = CandidateImageOperationGate()
    private val processId = UUID.randomUUID().toString()
    data class ImageChange(val id: String, val generation: Long, val process: String)
    internal fun preferences(context: Context) = context.getSharedPreferences("candidate-bar-surface", Context.MODE_PRIVATE)
    private fun file(context: Context) = AtomicFile(File(context.filesDir, "candidate-bar-background.png"))

    fun revision(context: Context): String = preferences(context).getString("revision", "") ?: ""
    private fun scoped(key: String) = key + ":" + ThemeManager.activeTheme.name
    internal fun isBlurKey(key: String?) = key == "blur" || key == scoped("blur")

    // Existing global values remain the initial defaults until each theme is adjusted.
    fun blurEnabled(context: Context): Boolean = with(preferences(context)) {
        getBoolean(scoped("blur"), getBoolean("blur", Build.VERSION.SDK_INT >= 31))
    }
    fun setBlurEnabled(context: Context, enabled: Boolean) { preferences(context).edit().putBoolean(scoped("blur"), enabled).apply() }
    fun toolbarBlur(context: Context): Int = with(preferences(context)) {
        getInt(scoped("toolbar-blur"), getInt("toolbar-blur", 60)).coerceIn(0, 100)
    }
    fun setToolbarBlur(context: Context, value: Int) {
        preferences(context).edit().putInt(scoped("toolbar-blur"), value.coerceIn(0, 100)).apply()
    }
    fun hasImage(context: Context): Boolean = file(context).baseFile.isFile

    /** Call as soon as the user begins choosing an image. */
    @Synchronized
    fun beginImageChange(context: Context): ImageChange {
        val change = ImageChange(UUID.randomUUID().toString(), imageChanges.begin(), processId)
        preferences(context).edit().putString("image-operation-id", change.id).apply()
        return change
    }

    /** Reconnect an outstanding chooser after fragment or process recreation. */
    @Synchronized
    fun restoreImageChange(context: Context, saved: ImageChange): ImageChange? {
        val sameProcess = saved.process == processId
        val activeId = preferences(context).getString("image-operation-id", null)
        if (!CandidateImageRestorePolicy.canRestore(saved.id, activeId, sameProcess,
                imageChanges.isCurrent(saved.generation))) return null
        return if (sameProcess) saved else ImageChange(saved.id, imageChanges.begin(), processId)
    }

    fun isCurrentImageChange(operation: ImageChange): Boolean =
        operation.process == processId && imageChanges.isCurrent(operation.generation)

    /** Call on an IO dispatcher. Obsolete or failed imports leave the current image intact. */
    fun save(context: Context, uri: Uri, operation: ImageChange): Boolean {
        if (!isCurrentImageChange(operation)) return false
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        requireNotNull(resolver.openInputStream(uri)).use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法读取图片" }
        val sample = CandidateBackgroundSizing.sampleSize(bounds.outWidth, bounds.outHeight)
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = requireNotNull(resolver.openInputStream(uri)).use { BitmapFactory.decodeStream(it, null, options) }
            ?: error("无法读取图片")
        // Each import compresses to its own AtomicFile; only the final rename is
        // serialized, so cancelling/resetting never waits for image compression.
        try {
            val staging = AtomicFile(File.createTempFile("candidate-bar-", ".png", context.filesDir))
            try {
                val output = staging.startWrite()
                try {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "无法保存图片" }
                    staging.finishWrite(output)
                } catch (e: Exception) {
                    staging.failWrite(output)
                    throw e
                }
                return imageChanges.commitIfCurrent(operation.generation) {
                    val target = file(context)
                    // Recover any previous AtomicFile write before replacing its base.
                    try { target.openRead().close() } catch (_: FileNotFoundException) { }
                    Os.rename(staging.baseFile.absolutePath, target.baseFile.absolutePath)
                    preferences(context).edit().putString("revision", UUID.randomUUID().toString()).apply()
                }
            } finally {
                staging.delete()
            }
        } finally { bitmap.recycle() }
    }

    /** Call on an IO dispatcher. */
    fun read(context: Context): Bitmap? = runCatching {
        file(context).openRead().use { BitmapFactory.decodeStream(it) }
    }.getOrNull()

    @Synchronized
    fun reset(context: Context) {
        val operation = beginImageChange(context)
        imageChanges.commitIfCurrent(operation.generation) {
            file(context).delete()
            preferences(context).edit().putString("revision", UUID.randomUUID().toString()).apply()
        }
    }
}
