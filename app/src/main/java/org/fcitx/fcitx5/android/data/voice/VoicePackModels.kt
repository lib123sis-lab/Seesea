/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.voice

import android.content.Context
import org.fcitx.fcitx5.android.data.storage.DataDirOwnership
import timber.log.Timber
import java.io.File
import java.security.MessageDigest

/** One remote file of an optional voice pack and the checks it must pass before installation. */
internal data class VoicePackFile(
    val remote: String,
    val local: String,
    val bytes: Long,
    val sha256: String,
)

/**
 * An optional voice pack downloaded after installation.
 *
 * [baseUrl] is a directory URL ending with `/`; [remote] is appended to it. Both a Hugging Face
 * mirror (`.../resolve/main/`) and a GitHub release asset directory
 * (`.../releases/download/<tag>/`) work, so a pack can move hosts without touching the downloader.
 */
internal data class VoicePack(
    val id: String,
    val baseUrl: String,
    val directory: String,
    val files: List<VoicePackFile>,
    val license: String,
    val source: String,
) {
    val totalBytes: Long = files.sumOf { it.bytes }
}

/**
 * Descriptors and on-disk helpers for optional voice packs.
 *
 * Unlike the built-in recognition models (which live under `filesDir/voice/<lang>-sherpa`), packs
 * are independent add-ons installed under `filesDir/voice-models/<pack>/`. Only [install] writes
 * into a pack directory: downloaders stage files under cacheDir first, so a half-finished download
 * can never pass [isAvailable].
 */
internal object VoicePackModels {
    const val PUNCT = "punct"

    /**
     * Chinese/English punctuation restoration (CT-Transformer, INT8 ONNX).
     *
     * The ONNX file embeds its token table as model metadata, which is what the sherpa-onnx
     * `OfflinePunctuation` Java API reads; no separate tokens file is needed at runtime.
     */
    val PUNCT_PACK = VoicePack(
        id = PUNCT,
        baseUrl = "https://hf-mirror.com/ranger810/sherpa-onnx-punct-ct-transformer-zh-en-vocab272727-2024-04-12-int8/resolve/main/",
        directory = "punct",
        files = listOf(
            VoicePackFile(
                remote = "model.int8.onnx",
                local = "model.int8.onnx",
                bytes = 75_519_198L,
                sha256 = "65a3fb9f5ad7bfb96bf69e0dc4481df97f6ee60513c1d94ce981ba6effd524b1",
            ),
        ),
        license = "Apache-2.0",
        source = "https://hf-mirror.com/ranger810/sherpa-onnx-punct-ct-transformer-zh-en-vocab272727-2024-04-12-int8",
    )

    private val PACKS = listOf(PUNCT_PACK)

    fun packs(): List<VoicePack> = PACKS

    fun pack(id: String): VoicePack = PACKS.first { it.id == id }

    fun directory(context: Context, pack: VoicePack): File =
        File(File(context.filesDir, "voice-models"), pack.directory)

    /** True when every file is present with the expected byte count (a cheap pre-flight check). */
    fun isAvailable(context: Context, pack: VoicePack): Boolean = runCatching {
        val directory = directory(context, pack)
        pack.files.all { File(directory, it.local).length() == it.bytes }
    }.getOrDefault(false)

    /** Approximate size in MiB, used by the settings screen before downloading. */
    fun sizeInMib(pack: VoicePack): Long = pack.totalBytes / (1024L * 1024L)

    fun file(context: Context, pack: VoicePack, name: String): File =
        File(directory(context, pack), name)

    /** Moves one verified file into place; callers run this on IO. */
    fun install(context: Context, pack: VoicePack, file: VoicePackFile, temp: File) {
        val directory = directory(context, pack)
        check(directory.isDirectory || directory.mkdirs()) { "无法创建模型目录" }
        val target = File(directory, file.local)
        if (target.exists()) target.delete()
        check(temp.renameTo(target)) { "无法保存模型文件: ${file.local}" }
        // Staged in cacheDir; adopt so StorageStats counts it as data, not cache.
        DataDirOwnership.adopt(target)
        check(target.length() == file.bytes) { "模型文件大小不符: ${file.local}" }
        Timber.i("voice pack %s: installed %s (%d bytes)", pack.id, target.name, target.length())
    }

    /** Removes every file of [pack]; callers run this on IO. */
    fun delete(context: Context, pack: VoicePack): Boolean {
        val directory = directory(context, pack)
        val removed = directory.deleteRecursively()
        Timber.i("voice pack %s: removed %s (%s)", pack.id, directory.name, removed)
        return removed
    }

    /** Lower-case hex SHA-256 of [file]; downloaders verify the published checksum before install. */
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
