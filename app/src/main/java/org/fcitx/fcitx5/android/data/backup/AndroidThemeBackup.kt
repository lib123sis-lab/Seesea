// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.graphics.BitmapFactory
import android.system.Os
import android.media.MediaMetadataRetriever
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.utils.appContext
import java.io.File

/** Restore referenced images first; publish each theme JSON last via a same-directory rename. */
internal object AndroidThemeBackup {
    private fun directory() = File(requireNotNull(appContext.getExternalFilesDir(null)).canonicalFile, "theme")

    fun plan(backup: InspectedBackup): List<BackupThemeMigration.PlannedTheme> {
        val protected = ThemeManager.getAllThemes().filterNot { it is Theme.Custom }.map { it.name }.toSet()
        return BackupThemeMigration.plan(backup, directory(), protected, { file ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            BackupThemeMigration.ImageInfo(bounds.outWidth, bounds.outHeight, bounds.outMimeType.orEmpty())
        }, ::inspectVideo)
    }

    private fun inspectVideo(file: File): BackupThemeMigration.VideoInfo {
        val metadata = MediaMetadataRetriever()
        try {
            file.inputStream().use { metadata.setDataSource(it.fd) }
            fun field(key: Int) = requireNotNull(metadata.extractMetadata(key))
            require(field(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
            return BackupThemeMigration.VideoInfo(
                field(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt(),
                field(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt(),
                field(MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
                field(MediaMetadataRetriever.METADATA_KEY_DURATION).toLong()
            )
        } finally {
            metadata.release()
        }
    }

    fun install(themes: List<BackupThemeMigration.PlannedTheme>) {
        val dir = directory()
        require(dir.absoluteFile == dir.canonicalFile && (dir.isDirectory || dir.mkdirs()))
        fun publish(name: String, write: (File) -> Unit) {
            val target = File(dir, name)
            require(target.parentFile == dir && target.canonicalFile == target.absoluteFile)
            val temp = File.createTempFile("theme-", ".part", dir)
            try {
                write(temp)
                Os.rename(temp.path, target.path)
            } finally {
                temp.delete()
            }
        }
        val published = mutableSetOf<String>()
        for (theme in themes) {
            for ((name, image) in theme.images) if (published.add(name)) publish(name) { temp ->
                val actual = temp.outputStream().use { BackupArchive.hash(image.source, image.bytes, it) }
                require(actual == (image.bytes to image.sha256))
            }
            publish(theme.jsonFileName) { it.writeBytes(theme.jsonBytes) }
        }
    }
}
