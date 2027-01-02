package org.fcitx.fcitx5.android.data.theme

import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.errorRuntime
import org.fcitx.fcitx5.android.utils.extract
import org.fcitx.fcitx5.android.utils.withTempDir
import timber.log.Timber
import java.io.File
import java.io.FileFilter
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object ThemeFilesManager {

    private val dir = File(appContext.getExternalFilesDir(null), "theme").also { it.mkdirs() }

    private fun themeFile(theme: Theme.Custom) = File(dir, theme.name + ".json")

    fun newCustomBackgroundImages(): Triple<String, File, File> = backgroundImages(UUID.randomUUID().toString())

    private fun backgroundImages(themeName: String): Triple<String, File, File> {
        val croppedImageFile = File(dir, "$themeName-cropped.png")
        val srcImageFile = File(dir, "$themeName-src")
        return Triple(themeName, croppedImageFile, srcImageFile)
    }

    fun saveThemeFiles(theme: Theme.Custom, preserveOrder: Boolean = false) {
        // A failed rename must leave the old JSON readable and keep gallery numbering stable.
        val target = themeFile(theme)
        val previousTime = if (preserveOrder) target.lastModified() else 0L
        val staged = File.createTempFile("theme-", ".tmp", dir)
        try {
            staged.writeText(Json.encodeToString(CustomThemeSerializer, theme))
            if (previousTime > 0L) staged.setLastModified(previousTime)
            if (!staged.renameTo(target)) throw java.io.IOException("Could not save theme")
        } finally {
            staged.delete()
        }
    }

    fun releaseSource(file: File) {
        if (SharedVideoSource.shared(file.name)) {
            // Never break another theme. On unreadable metadata err on the side of retaining it.
            val siblings = dir.listFiles { f -> f.extension == "json" } ?: return
            if (siblings.any { runCatching { it.readText().contains(file.name) }.getOrDefault(true) }) return
        }
        file.delete()
    }

    fun deleteThemeFiles(theme: Theme.Custom) {
        themeFile(theme).delete()
        theme.backgroundImage?.let {
            File(it.croppedFilePath).delete()
            releaseSource(File(it.srcFilePath))
        }
    }

    fun listThemes(): MutableList<Theme.Custom> {
        val files = dir.listFiles(FileFilter { it.extension == "json" }) ?: return mutableListOf()
        return files
            .sortedByDescending { it.lastModified() } // newest first
            .mapNotNull decode@{
                val (theme, migrated) = runCatching {
                    Json.decodeFromString(CustomThemeSerializer.WithMigrationStatus, it.readText())
                }.getOrElse { e ->
                    MissingAssetPolicy.report(MissingAssetPolicy.Kind.THEME, it.name)
                    Timber.w("Failed to decode theme file ${it.absolutePath}: ${e.message}")
                    return@decode null
                }
                if (theme.backgroundImage != null) {
                    if (!File(theme.backgroundImage.croppedFilePath).exists() ||
                        (!theme.backgroundImage.videoLoop && !File(theme.backgroundImage.srcFilePath).exists())
                    ) {
                        MissingAssetPolicy.report(MissingAssetPolicy.Kind.THEME, theme.name)
                        Timber.w("Cannot find background image file for theme ${theme.name}")
                        return@decode null
                    }
                }
                // Update the saved file if migration happens
                if (migrated) {
                    saveThemeFiles(theme)
                }
                return@decode theme
            }.toMutableList()
    }

    /**
     * [dest] will be closed on finished
     */
    fun exportTheme(theme: Theme.Custom, dest: OutputStream) =
        runCatching {
            ZipOutputStream(dest.buffered()).use { zipStream ->
                // we don't export the internal path of images
                val tweakedTheme = theme.backgroundImage?.let {
                    theme.copy(
                        backgroundImage = theme.backgroundImage.copy(
                            croppedFilePath = theme.backgroundImage.croppedFilePath
                                .substringAfterLast('/'),
                            srcFilePath = if (theme.backgroundImage.videoLoop) theme.name + "-src"
                                else theme.backgroundImage.srcFilePath.substringAfterLast('/'),
                        )
                    )
                } ?: theme
                if (tweakedTheme.backgroundImage != null) {
                    requireNotNull(theme.backgroundImage)
                    // write cropped image
                    zipStream.putNextEntry(ZipEntry(tweakedTheme.backgroundImage.croppedFilePath))
                    File(theme.backgroundImage.croppedFilePath).inputStream()
                        .use { it.copyTo(zipStream) }
                    // write src image
                    zipStream.putNextEntry(ZipEntry(tweakedTheme.backgroundImage.srcFilePath))
                    File(theme.backgroundImage.srcFilePath).inputStream()
                        .use { it.copyTo(zipStream) }
                }
                // write json
                zipStream.putNextEntry(ZipEntry("${tweakedTheme.name}.json"))
                zipStream.write(
                    Json.encodeToString(CustomThemeSerializer, tweakedTheme)
                        .encodeToByteArray()
                )
                // done
                zipStream.closeEntry()
            }
        }

    /** Import into the custom gallery without replacing a theme already in use. */
    fun importTheme(src: InputStream, name: String): Result<Boolean> =
        importWithReport(src, name).map { it == R.string.theme_migrated }

    internal fun importWithReport(src: InputStream, name: String): Result<Int> = runCatching {
        src.buffered().use { input ->
            withTempDir { tempDir ->
                input.mark(4)
                val archive = input.read() == 'P'.code && input.read() == 'K'.code
                input.reset()
                val entries = if (archive) {
                    try {
                        ZipInputStream(input).use { it.extract(tempDir) }.filter { it.isFile }
                    } catch (e: java.util.zip.ZipException) {
                        if (e.message?.contains("encrypt", ignoreCase = true) == true)
                            errorRuntime(R.string.theme_import_locked)
                        errorRuntime(R.string.theme_import_unsupported)
                    }
                } else {
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext !in setOf("yaml", "yml", "conf", "ini", "toml", "json", "xml"))
                        errorRuntime(R.string.theme_import_unsupported)
                    val file = File(tempDir, "theme.$ext")
                    file.outputStream().use { output ->
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 1048576) errorRuntime(R.string.theme_import_unsupported)
                            output.write(buffer, 0, count)
                        }
                    }
                    listOf(file)
                }
                val json = entries.singleOrNull { it.extension.equals("json", ignoreCase = true) }
                    ?.takeIf { it.length() <= 1048576 }
                val data = json?.readText()
                if (json == null || data == null || !data.contains("\"keyBackgroundColor\"") ||
                    !data.contains("\"isDark\"")) {
                    return@withTempDir SkinConversion.convert(tempDir, name, ::saveImported)
                }
                if (importNative(data, entries - json)) R.string.theme_migrated else R.string.theme_import_native
            }
        }
    }

    private fun importNative(data: String, media: List<File>): Boolean {
        val (theme, migrated) = Json.decodeFromString(
            CustomThemeSerializer.WithMigrationStatus, data
        )
        val id = theme.name
        if (id.isBlank() || id == "." || id == ".." || id.toByteArray().size > 128 ||
            id.any { it.code < 32 || it.code == 127 || it in "/\\:<>\"|?*" }
        ) errorRuntime(R.string.exception_theme_json)
        val existing = ThemeManager.resolveTheme(id)
        if (existing != null && existing !is Theme.Custom)
            errorRuntime(R.string.exception_theme_name_clash)
        val fresh = if (existing == null && !themeFile(theme).exists()) theme
            else theme.copy(name = UUID.randomUUID().toString())
        saveImported(fresh, media)
        return migrated
    }

    private fun saveImported(theme: Theme.Custom, media: List<File>) {
        val image = theme.backgroundImage ?: return saveThemeFiles(theme)
        // Archive paths are lookup keys only. All targets belong to the new theme.
        fun mediaFile(key: String) = media.singleOrNull { it.name == key && it.length() > 0 }
        val source = mediaFile(image.srcFilePath) ?: errorRuntime(R.string.exception_theme_src_image)
        val preview = mediaFile(image.croppedFilePath) ?: errorRuntime(R.string.exception_theme_cropped_image)
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(preview.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth.toLong() * bounds.outHeight > 16777216L)
            errorRuntime(R.string.exception_theme_cropped_image)

        val (_, crop, original) = backgroundImages(theme.name)
        check(!crop.exists() && !original.exists())
        var savedSource: File? = null
        try {
            preview.copyTo(crop)
            val input = if (image.videoLoop) SharedVideoSource.store(source, dir) else source.copyTo(original)
            savedSource = input
            saveThemeFiles(theme.copy(backgroundImage = image.copy(
                croppedFilePath = crop.path, srcFilePath = input.path
            )))
        } catch (e: Exception) {
            crop.delete()
            if (image.videoLoop) savedSource?.let(::releaseSource) else original.delete()
            throw e
        }
    }
}
