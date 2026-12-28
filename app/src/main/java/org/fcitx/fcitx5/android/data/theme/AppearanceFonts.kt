/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.system.Os
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.utils.queryFileName
import java.security.MessageDigest
import java.io.File
import java.io.IOException

/** Settings and keyboard use the same local choice, with a system fallback for missing glyphs. */
object AppearanceFonts {
    private const val MAX_FONT_BYTES = 32L * 1024 * 1024
    private val faces = mutableMapOf<KeyboardFontFamily, Typeface>()
    private var importedTypeface: Typeface? = null

    @Synchronized
    fun baseTypeface(context: Context, family: KeyboardFontFamily): Typeface? = when {
        family == KeyboardFontFamily.Imported -> {
            importedTypeface ?: importedFile(context).takeIf(File::isFile)?.let { font ->
                runCatching { buildTypeface(font) }.getOrNull()?.also { importedTypeface = it }
            }
        }
        family.assetName != null -> faces[family] ?: runCatching {
            Typeface.createFromAsset(context.assets, family.assetName)
        }.getOrNull()?.also { faces[family] = it }
        else -> null
    }

    /** Keep the selected face warm. Preview fonts are reconstructible from local assets. */
    @Synchronized
    fun trim(keep: KeyboardFontFamily) {
        faces.keys.retainAll(setOf(keep))
        if (keep != KeyboardFontFamily.Imported) importedTypeface = null
    }

    internal data class Entry(val id: String, val name: String)

    private const val LEGACY = "appearance-font"
    private const val ACTIVE = "active"
    private fun prefs(context: Context) = context.getSharedPreferences("appearance-fonts", Context.MODE_PRIVATE)
    private fun folder(context: Context) = File(context.filesDir, "appearance-fonts")
    private fun file(context: Context, id: String): File {
        if (id == LEGACY) return File(context.filesDir, LEGACY)
        require(id.matches(Regex("[a-f0-9]{64}")))
        return File(folder(context), id)
    }

    // The single pre-library font keeps its path, even when another import is selected.
    internal fun selected(context: Context) = prefs(context).getString(ACTIVE, LEGACY) ?: LEGACY
    internal fun label(context: Context, id: String) =
        prefs(context).getString(id, null) ?: context.getString(R.string.keyboard_font_imported)

    internal fun entries(context: Context): List<Entry> = buildList {
        if (file(context, LEGACY).isFile) add(Entry(LEGACY, label(context, LEGACY)))
        folder(context).listFiles()?.filter { it.isFile && it.name.matches(Regex("[a-f0-9]{64}")) }
            ?.forEach { add(Entry(it.name, label(context, it.name))) }
    }.sortedBy { it.name }

    internal fun preview(context: Context, id: String) = buildTypeface(file(context, id))

    @Synchronized
    internal fun activate(context: Context, id: String, face: Typeface) {
        require(file(context, id).isFile)
        prefs(context).edit().putString(ACTIVE, id).apply()
        importedTypeface = face
    }

    /** An unselected font in a restored library must not inherit the destination's cached face. */
    @Synchronized
    internal fun clearSelection(context: Context) {
        check(prefs(context).edit().remove(ACTIVE).commit())
        importedTypeface = null
    }

    @Synchronized
    internal fun remove(context: Context, id: String): Boolean {
        val active = id == selected(context)
        val target = file(context, id)
        if (target.exists() && !target.delete()) throw IOException("Unable to delete font")
        val edit = prefs(context).edit().remove(id)
        if (active) {
            importedTypeface = null
            edit.remove(ACTIVE)
        }
        edit.apply()
        return active
    }

    internal fun importFont(context: Context, uri: Uri): Pair<Entry, Typeface> {
        val name = runCatching { context.contentResolver.queryFileName(uri) }.getOrNull()
            ?.substringBeforeLast('.')?.trim()?.take(80)?.takeIf { it.isNotBlank() }
        val digest = MessageDigest.getInstance("SHA-256")
        val dir = folder(context).apply { mkdirs() }
        val temp = File.createTempFile("appearance-", ".font", dir)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Missing font stream")
            input.use { source ->
                temp.outputStream().buffered().use { sink ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count == -1) break
                        total += count
                        require(total <= MAX_FONT_BYTES) { "Font exceeds maximum size" }
                        digest.update(buffer, 0, count)
                        sink.write(buffer, 0, count)
                    }
                }
            }
            val font = buildTypeface(temp)
            val id = digest.digest().joinToString("") { "%02x".format(it) }
            val entry = Entry(id, name ?: id.take(10))
            synchronized(this) {
                Os.rename(temp.absolutePath, file(context, id).absolutePath)
                prefs(context).edit().putString(id, entry.name).apply()
            }
            return entry to font
        } finally {
            temp.delete()
        }
    }

    private fun buildTypeface(file: File): Typeface {
        val signature = file.inputStream().buffered().use { source ->
            ByteArray(4).also { java.io.DataInputStream(source).readFully(it) }
        }
        val openType = signature.contentEquals("OTTO".toByteArray(Charsets.US_ASCII))
        val trueType = signature.contentEquals(byteArrayOf(0, 1, 0, 0))
        require(openType || trueType) { "Expected an OpenType or TrueType font" }
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
            checkNotNull(Typeface.Builder(file).build()) { "Invalid font tables" }
        else Typeface.createFromFile(file)
    }

    private fun importedFile(context: Context) = file(context, selected(context))
}
