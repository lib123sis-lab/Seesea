/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import timber.log.Timber
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Locates and builds the sherpa-onnx streaming models shared by the inline voice row and the voice
 * window.
 *
 * The bilingual transducer ships as four APK assets. Absolute paths are retained only
 * for verified legacy copies and separately installed packs.
 */
internal object SherpaVoiceModels {
    private val modelLock = ReentrantLock()

    const val BILINGUAL = "bilingual"
    const val CHINESE = "cn"
    const val CHINESE_HQ = "cn-hq"
    const val ENGLISH = "en"

    /** One remote file and where it lands inside the model directory. */
    data class ModelFile(val remote: String, val local: String, val bytes: Long, val sha256: String)

    data class Model(val repository: String, val revision: String, val files: List<ModelFile>) {
        val totalBytes: Long = files.sumOf { it.bytes }
    }

    // SHA-256 values: maintainer Hugging Face LFS metadata at the revisions below;
    // tokens.txt hashes were calculated from revision-pinned files after matching Git blob IDs.
    private val FILES_CHINESE = listOf(
        ModelFile("encoder-epoch-99-avg-1.int8.onnx", "encoder.int8.onnx", 21_621_684L, "1c556ea57cec304e55ec4b72e52c1cc098bb01476ed7d90f3de939fe126487b1"),
        ModelFile("decoder-epoch-99-avg-1.int8.onnx", "decoder.int8.onnx", 1_888_682L, "22f123bb8cba9b38974b3df18a3f45e7081f4985ebb2e075d9f21f618c468bbf"),
        ModelFile("joiner-epoch-99-avg-1.int8.onnx", "joiner.int8.onnx", 1_795_562L, "a7cf9d82757bdcf786059454495a9ca95e4bd7347f72473fc08d794475c36169"),
        ModelFile("tokens.txt", "tokens.txt", 48_697L, "8b294db9045d6e5f94647f4c1eec1af4da143a75053c399611444b378ff966ac"),
    )

    private val FILES_CHINESE_HQ = listOf(
        ModelFile(
            "encoder-epoch-20-avg-1-chunk-16-left-128.int8.onnx",
            "encoder.int8.onnx",
            70_104_213L, "d6380c74c75aaf37a739061a9197440fc5ca3f73ee339e588268eff2e9d3bf84",
        ),
        ModelFile(
            "decoder-epoch-20-avg-1-chunk-16-left-128.onnx",
            "decoder.int8.onnx",
            5_165_084L, "93f0df50c2834fe225bbabd664d59fc2488b15736fbc6acaabddec3188dea9b4",
        ),
        ModelFile(
            "joiner-epoch-20-avg-1-chunk-16-left-128.int8.onnx",
            "joiner.int8.onnx",
            1_033_417L, "7fa442b8b35b1ab217dbceadb57a7da5388ee445c6c722eab576a57071e0dcea",
        ),
        ModelFile("tokens.txt", "tokens.txt", 18_626L, "6722bd1585f46f84456b29c3550a343a3cc375b971645773c02ed8e0b4e2405c"),
    )

    private val FILES_ENGLISH = listOf(
        ModelFile("encoder-epoch-99-avg-1.int8.onnx", "encoder.int8.onnx", 42_845_182L, "3810755ce7c3ab26b42a8bcf39d191308fa27fb0f53358823ba46141d03b7eb3"),
        ModelFile("decoder-epoch-99-avg-1.int8.onnx", "decoder.int8.onnx", 539_499L, "21e2a2acd961b3ac72f55be2f10f1a285e1b0b0ba010d7c0b6eab141411b163c"),
        ModelFile("joiner-epoch-99-avg-1.int8.onnx", "joiner.int8.onnx", 259_572L, "e085d73b593cf9b0707f370dbd656d58327d3fe36d80d849202ef81df02cb01e"),
        ModelFile("tokens.txt", "tokens.txt", 5_048L, "49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb"),
    )

    /** Extracted and verified by bundled-voice.gradle.kts before packaging. */
    private val FILES_BILINGUAL = listOf(
        ModelFile("encoder.int8.onnx", "encoder.int8.onnx", 181_895_032L, "8fa764187a261844f859d7143ebaa563af5d10adfece4c18a8f414c88cba2a9b"),
        ModelFile("decoder.int8.onnx", "decoder.int8.onnx", 13_091_040L, "1a70c593d71e53f023f5f55b0b4cfff5055abb786ee3992e5f63dc2e273cc4fa"),
        ModelFile("joiner.int8.onnx", "joiner.int8.onnx", 3_228_404L, "1ed689c5ed19dbaa725d9d191bb4822b5f4855a39e1ffd28cbc1f340d25b2ee0"),
        ModelFile("tokens.txt", "tokens.txt", 56_317L, "a8e0e4ec53810e433789b54a5c0134a7eaa2ffca595a6334d54c00da858841d3"),
    )

    internal const val BUNDLED_ROOT = "voice/bilingual"

    private val MODELS = mapOf(
        BILINGUAL to Model(
            "csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20",
            "1cf3d51b0e61f1e1f7acbba0e0f34c1a1e0bf9ad",
            FILES_BILINGUAL,
        ),
        CHINESE to Model(
            "csukuangfj/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23",
            "204ad334e2e683fd295359930cc16fc0432a23ac",
            FILES_CHINESE,
        ),
        CHINESE_HQ to Model(
            "csukuangfj/sherpa-onnx-streaming-zipformer-multi-zh-hans-int8-2023-12-13",
            "115a233a980d0a38536c8320e5c54f2fd2aa5416",
            FILES_CHINESE_HQ,
        ),
        ENGLISH to Model(
            "csukuangfj/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17",
            "d42f2d9f7ca24806fb667456a18a9f1b60f70d16",
            FILES_ENGLISH,
        ),
    )

    fun languageOf(language: String): String = BILINGUAL

    /** Both speech languages share the packaged bilingual transducer. */
    fun recognitionLanguage(context: Context, language: String): String = BILINGUAL

    fun model(language: String): Model = MODELS.getValue(languageOf(language))

    fun files(language: String): List<ModelFile> = model(language).files

    /** Approximate size in MiB, used by the settings screen before downloading. */
    fun sizeInMib(language: String): Long = model(language).totalBytes / (1024L * 1024L)

    fun directory(context: Context, language: String): File {
        if (languageOf(language) == BILINGUAL) {
            return File(File(context.filesDir, "voice"), "bilingual-sherpa")
        }
        val target = File(File(context.filesDir, "voice"), "${languageOf(language)}-sherpa")
        val backup = File(target.parentFile, target.name + ".backup")
        // Cheap checks can run on the UI thread: never wait for hashing or native initialization.
        if (backup.exists() && modelLock.tryLock()) {
            try {
                if (!target.exists() && backup.exists()) {
                    check(backup.renameTo(target)) { "无法恢复语音模型" }
                } else if (target.exists() && backup.exists() &&
                    model(language).files.any { File(target, it.local).length() != it.bytes }) {
                    // Incomplete new group: retain it separately while restoring the previous group.
                    val rejected = File(target.parentFile, target.name + ".rejected")
                    if (!rejected.exists() && target.renameTo(rejected) && !backup.renameTo(target)) {
                        rejected.renameTo(target)
                    }
                }
            } finally { modelLock.unlock() }
        }
        return target
    }

    /** Check the directory before JNI: some native builds abort on a missing asset. */
    fun ensureBundled(context: Context): Boolean = try {
        val names = context.assets.list(BUNDLED_ROOT).orEmpty()
        FILES_BILINGUAL.all { it.local in names }
    } catch (_: java.io.IOException) {
        false
    }

    private fun verified(directory: File, language: String): Boolean =
        model(language).files.all { SherpaIntegrity.valid(File(directory, it.local), it.bytes, it.sha256) }

    /** Must run on IO; the lock also covers recognizer file opening and deletion. */
    fun installGroup(context: Context, language: String, stage: File) = modelLock.withLock {
        val target = directory(context, language)
        check(SherpaPromotion.recover(target) { verified(it, language) }) { "无法恢复语音模型" }
        check(SherpaPromotion.promote(target, stage) { verified(it, language) }) { "语音模型校验或保存失败" }
    }

    /** Cheap check only. The build verifies assets and the IO caller verifies legacy copies. */
    fun isAvailable(context: Context, language: String): Boolean = runCatching {
        if (languageOf(language) == BILINGUAL && ensureBundled(context)) return@runCatching true
        val directory = directory(context, language)
        model(language).files.all { File(directory, it.local).length() == it.bytes }
    }.getOrDefault(false)

    /** Builds a recognizer for [language]; throws when its model files are missing. */
    fun createRecognizer(context: Context, language: String): OnlineRecognizer = modelLock.withLock {
        val lang = recognitionLanguage(context, language)
        val modelDir = directory(context, lang)
        // Never enter the JNI static initializer on a build whose native stack is broken: a
        // failed class initialization is sticky for the whole process, so one unlucky probe would
        // poison every later attempt until the IME restarts.
        val engine = VoiceEngineReport.snapshot(context)
        if (!engine.ok) {
            throw VoiceEngineLoadException("语音引擎不可用：" + engine.reason())
        }
        fun openDisk(): OnlineRecognizer = OnlineRecognizer(null, config(modelDir.absolutePath, lang))
        try {
            if (lang != BILINGUAL) {
                check(SherpaPromotion.recover(modelDir) { verified(it, lang) }) { "无法恢复语音模型" }
                if (!verified(modelDir, lang)) throw VoiceModelMissingException("语音模型校验失败")
                return@withLock openDisk()
            }
            BundledVoiceMigration.open(
                directory = modelDir,
                names = FILES_BILINGUAL.map { it.local },
                verified = { verified(modelDir, lang) },
                fromApk = {
                    if (!ensureBundled(context)) throw VoiceModelMissingException("内置语音模型尚未就绪")
                    val recognizer = OnlineRecognizer(context.assets, config(BUNDLED_ROOT, lang))
                    // Probe a real stream before retiring an old extraction on upgrade.
                    if (modelDir.isDirectory) {
                        try {
                            recognizer.createStream().release()
                        } catch (error: Throwable) {
                            recognizer.release()
                            throw error
                        }
                    }
                    recognizer
                },
                fromDisk = ::openDisk,
            )
        } catch (error: LinkageError) {
            VoiceEngineReport.invalidate()
            throw VoiceEngineLoadException(VoiceEngineReport.describe(error), error)
        }
    }

    private fun config(directory: String, lang: String): OnlineRecognizerConfig {
        val transducer = OnlineTransducerModelConfig(
            encoder = "$directory/encoder.int8.onnx",
            decoder = "$directory/decoder.int8.onnx",
            joiner = "$directory/joiner.int8.onnx",
        )
        val model = OnlineModelConfig(
            transducer = transducer,
            tokens = "$directory/tokens.txt",
            numThreads = 2,
            provider = "cpu",
            // 高精度中文包（multi-zh-hans-int8-2023-12-13）是 zipformer2 结构
            // （encoder/decoder 名带 chunk-16-left-128，metadata 里没有 attention_dims）。
            // 按 v1 的 "zipformer" 解析会在 InitEncoder 里直接原生崩溃，进程无 Java 栈可抓。
            modelType = if (lang == CHINESE_HQ) "zipformer2" else "zipformer",
        )
        return OnlineRecognizerConfig(
            modelConfig = model,
            enableEndpoint = true,
            decodingMethod = "greedy_search",
        )
    }

    /** Removes every file of [language]; callers run this on IO. */
    fun delete(context: Context, language: String): Boolean = modelLock.withLock {
        val directory = directory(context, language)
        if (!SherpaPromotion.recover(directory) { verified(it, language) }) return@withLock false
        val removed = directory.deleteRecursively()
        Timber.i("voice model: removed %s (%s)", directory.name, removed)
        removed
    }
}
