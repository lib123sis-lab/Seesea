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

    fun newCustomBackgroundImages(): Triple<String, File, File> {
        val themeName = UUID.randomUUID().toString()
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

    /**
     * @return (newCreated, theme, migrated)
     */
    fun importTheme(src: InputStream): Result<Triple<Boolean, Theme.Custom, Boolean>> =
        runCatching {
            ZipInputStream(src).use { zipStream ->
                withTempDir { tempDir ->
                    val extracted = zipStream.extract(tempDir)
                    val jsonFile = extracted.find { it.extension == "json" }
                        ?: errorRuntime(R.string.exception_theme_json)
                    val (decoded, migrated) = Json.decodeFromString(
                        CustomThemeSerializer.WithMigrationStatus,
                        jsonFile.readText()
                    )
                    if (ThemeManager.BuiltinThemes.find { it.name == decoded.name } != null)
                        errorRuntime(R.string.exception_theme_name_clash)
                    val oldTheme = ThemeManager.getTheme(decoded.name) as? Theme.Custom
                    val newCreated = oldTheme == null
                    val newTheme = if (decoded.backgroundImage != null) {
                        val srcName = decoded.backgroundImage.srcFilePath
                        require(File(srcName).name == srcName)
                        val srcFile = if (decoded.backgroundImage.videoLoop) {
                            SharedVideoSource.store(extracted.first { it.name == srcName }, dir)
                        } else {
                            require(!SharedVideoSource.shared(srcName))
                            File(dir, srcName)
                        }
                        val oldSrcFile = oldTheme?.backgroundImage?.srcFilePath?.let { File(it) }
                        val srcFileNameMatches = oldSrcFile?.name == srcFile.name
                        if (!decoded.backgroundImage.videoLoop) extracted.find { it.name == srcFile.name }
                            // allow overwriting background image files when theme and file names all are same
                            ?.copyTo(srcFile, overwrite = srcFileNameMatches)
                            ?: errorRuntime(R.string.exception_theme_src_image)
                        val croppedFile = File(dir, decoded.backgroundImage.croppedFilePath)
                        val oldCroppedFile =
                            oldTheme?.backgroundImage?.croppedFilePath?.let { File(it) }
                        val croppedFileNameMatches = oldCroppedFile?.name == croppedFile.name
                        extracted.find { it.name == croppedFile.name }
                            ?.copyTo(croppedFile, overwrite = croppedFileNameMatches)
                            ?: errorRuntime(R.string.exception_theme_cropped_image)
                        if (!srcFileNameMatches) {
                            if (oldSrcFile != null && !SharedVideoSource.shared(oldSrcFile.name)) oldSrcFile.delete()
                        }
                        if (!croppedFileNameMatches) {
                            oldCroppedFile?.delete()
                        }
                        decoded.copy(
                            backgroundImage = decoded.backgroundImage.copy(
                                croppedFilePath = croppedFile.path,
                                srcFilePath = srcFile.path
                            )
                        )
                    } else {
                        decoded
                    }
                    saveThemeFiles(newTheme)
                    Triple(newCreated, newTheme, migrated)
                }
            }
        }

}
