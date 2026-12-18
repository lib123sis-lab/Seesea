// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import android.content.Context
import org.fcitx.fcitx5.android.data.storage.DataDirOwnership
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Handwriting models are large (about 43 MiB), so the base model is treated as a downloadable
 * component like the voice packs (see [HandwritingModelStatus]): the copy under filesDir is used
 * when present, and the assets bundled in the APK are the offline fallback. The high-precision
 * pack, when installed, outranks both.
 *
 * The bundled copy can be removed from the APK with `-PexcludeBundledHandwriting=true`; the
 * default keeps it so a device without network still has handwriting on first use.
 */
object HandwritingModelStore {
    private const val ASSET_DIR = "handwriting"
    private const val CATALOGUE = "$ASSET_DIR/model-catalogue.json"
    private const val ARCHIVE = "handwriting-models.zip"
    private const val STAGING = "handwriting-models.tmp"
    val names = listOf("rec.onnx", "characters.txt", "handwriting-zh_CN.model")

    data class Spec(val name: String, val bytes: Long, val sha256: String)

    private fun catalogue(context: Context): JSONObject =
        context.assets.open(CATALOGUE).bufferedReader().use { JSONObject(it.readText()) }

    fun specs(context: Context): List<Spec> {
        val files = catalogue(context).getJSONArray("files")
        return names.mapIndexed { index, name ->
            val entry = files.getJSONObject(index)
            Spec(entry.getString("name"), entry.getLong("bytes"), entry.getString("sha256"))
        }
    }

    /**
     * Candidates in try order: hf-mirror → modelscope → huggingface (when the catalogue declares a
     * Hugging Face copy), then the listed GitHub sources, which are domestic accelerators; both
     * "sources" and the legacy "url" are honoured.
     */
    fun archiveUrls(context: Context): List<String> = runCatching {
        val archive = catalogue(context).optJSONObject("archive") ?: return@runCatching emptyList()
        val listed = archive.optJSONArray("sources")?.let { array ->
            (0 until array.length()).map { array.getString(it) }
        }.orEmpty()
        val sources = listed.ifEmpty { listOfNotNull(archive.optString("url")) }
        HandwritingModelMirrors.archiveUrls(HuggingFaceArchive.of(archive), sources)
    }.getOrDefault(emptyList())

    fun archiveBytes(context: Context): Long = runCatching {
        catalogue(context).optJSONObject("archive")?.optLong("bytes") ?: 0L
    }.getOrDefault(0L)

    fun bundled(context: Context): Boolean =
        runCatching { context.assets.list(ASSET_DIR)?.toList()?.containsAll(names) == true }.getOrDefault(false)

    fun dir(context: Context): File = File(context.filesDir, "handwriting-models")

    fun file(context: Context, name: String): File = File(dir(context), name)

    fun installed(context: Context): Boolean = runCatching {
        HandwritingPackFiles.complete(dir(context), specs(context))
    }.getOrDefault(false)

    fun ready(context: Context): Boolean = source(context).ready

    /** Base-model priority only (ignores the high-precision pack); the settings row uses this. */
    internal fun baseSource(context: Context): HandwritingModelSource = HandwritingModelSelection.select(
        highPrecision = false,
        downloaded = installed(context),
        bundled = bundled(context),
    )

    /** Full priority, including the high-precision pack; [open] uses this. */
    internal fun source(context: Context): HandwritingModelSource = HandwritingModelSelection.select(
        highPrecision = HandwritingHighPrecisionStore.installed(context),
        downloaded = installed(context),
        bundled = bundled(context),
    )

    /** Row state: a stale failure record never shadows a copy that is actually ready. */
    internal fun status(context: Context, downloading: Boolean = false): HandwritingModelStatus {
        val source = baseSource(context)
        return HandwritingModelStatus(
            source = source,
            downloading = downloading,
            lastFailure = if (source.ready) null else HandwritingDownloadRecovery.lastFailure(context)?.reason,
        )
    }

    fun installedBytes(context: Context): Long = runCatching {
        HandwritingPackFiles.bytes(dir(context), specs(context))
    }.getOrDefault(0L)

    /** Downloaded copy wins; the bundled assets are the offline fallback. */
    fun open(context: Context, name: String): InputStream {
        val selected = source(context)
        if (selected == HandwritingModelSource.HIGH_PRECISION) {
            val highPrecision = HandwritingHighPrecisionStore.file(context, name)
            if (highPrecision.isFile) return FileInputStream(highPrecision)
        }
        if (selected == HandwritingModelSource.DOWNLOADED) {
            val file = file(context, name)
            if (file.isFile) return FileInputStream(file)
        }
        if (bundled(context)) return context.assets.open("$ASSET_DIR/$name")
        val file = file(context, name)
        if (file.isFile) return FileInputStream(file)
        throw FileNotFoundException("$name is not available; download the handwriting model first")
    }

    fun download(context: Context, progress: (Long, Long) -> Unit) =
        downloadInto(context, dir(context), progress)

    /** Downloads the verified catalogue archive and installs it into [target] (H7 pack target). */
    internal fun downloadInto(context: Context, target: File, progress: (Long, Long) -> Unit) {
        val urls = archiveUrls(context)
        if (urls.isEmpty()) throw IOException("Handwriting model download is not configured")
        val specs = specs(context)
        val total = archiveBytes(context)
        val archive = File(context.cacheDir, ARCHIVE)
        val staging = File(context.cacheDir, "$STAGING-${target.name}")
        archive.delete()
        staging.deleteRecursively()
        if (!staging.mkdirs() && !staging.isDirectory) throw IOException("Cannot prepare handwriting model download")
        try {
            var failure: IOException? = null
            var stream: InputStream? = null
            for (url in urls) {
                try { stream = openRemote(url); break }
                catch (error: IOException) { failure = error }
            }
            val input = stream ?: throw failure ?: IOException("Handwriting model download failed")
            input.use {
                archive.outputStream().use { out ->
                    val buffer = ByteArray(1 shl 16)
                    var done = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        done += read
                        progress(done, if (total > 0) total else done)
                    }
                }
            }
            val expected = specs.associateBy { it.name }
            ZipInputStream(archive.inputStream().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val spec = expected[entry.name] ?: throw IOException("Unexpected handwriting model entry ${entry.name}")
                    val target = File(staging, spec.name)
                    val digest = MessageDigest.getInstance("SHA-256")
                    var size = 0L
                    target.outputStream().use { out ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            size += read
                        }
                    }
                    if (size != spec.bytes) throw IOException("${spec.name} size does not match the catalogue")
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(spec.sha256, ignoreCase = true)) {
                        throw IOException("${spec.name} checksum does not match the catalogue")
                    }
                    zip.closeEntry()
                }
            }
            target.deleteRecursively()
            if (!staging.renameTo(target)) throw IOException("Cannot install the handwriting model")
            DataDirOwnership.adopt(target)
        } finally {
            archive.delete()
            staging.deleteRecursively()
        }
    }

    fun delete(context: Context): Boolean = dir(context).deleteRecursively()

    private fun openRemote(url: String): InputStream {
        var current = URL(url)
        repeat(8) {
            val connection = current.openConnection() as HttpURLConnection
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "penguin-ime")
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_OK) return connection.inputStream
            if (code in 300..399) {
                val location = connection.getHeaderField("Location") ?: throw IOException("HTTP $code without Location")
                connection.disconnect()
                current = URL(current, location)
            } else {
                connection.disconnect()
                throw IOException("Handwriting model download failed: HTTP $code")
            }
        }
        throw IOException("Too many redirects while downloading the handwriting model")
    }
}

/** Reads the optional `archive.huggingFace` copy from the catalogue; absent means GitHub only. */
internal object HuggingFaceArchive {
    fun of(archive: JSONObject): HandwritingModelMirrors.HuggingFace? = runCatching {
        val copy = archive.optJSONObject("huggingFace") ?: return null
        val repository = copy.optString("repository").trim()
        val path = copy.optString("path").trim()
        if (repository.isEmpty() || path.isEmpty()) null
        else HandwritingModelMirrors.HuggingFace(repository, path)
    }.getOrNull()
}
