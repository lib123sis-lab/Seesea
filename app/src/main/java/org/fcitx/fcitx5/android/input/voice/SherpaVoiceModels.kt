/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import timber.log.Timber
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** One offline Qwen3-ASR model shared by both dictation entry points. */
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

    private val FILES_BILINGUAL = listOf(
        ModelFile("conv_frontend.onnx", "conv_frontend.onnx", 22082999L, "4be5a99e302566bfa94af3ae394764da02fc141693d70b849531f284ff954a4b"),
        ModelFile("encoder.int8.onnx", "encoder.int8.onnx", 182491662L, "60748d3e6744a57c9c91e1b17424a6c2990567e8adceb0783940c03ed98fa9d9"),
        ModelFile("decoder.int8.onnx", "decoder.int8.onnx", 755914231L, "4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771"),
        ModelFile("tokenizer/merges.txt", "tokenizer/merges.txt", 1671853L, "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5"),
        ModelFile("tokenizer/vocab.json", "tokenizer/vocab.json", 2776833L, "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910"),
        ModelFile("tokenizer/tokenizer_config.json", "tokenizer/tokenizer_config.json", 12487L, "4942d005604266809309cabc9f4e9cb89ce855d59b14681fdc0e1cc62ea26c4c"),
    )

    internal const val BUNDLED_ROOT = "voice/qwen3-asr"

    private val MODELS = mapOf(
        BILINGUAL to Model(
            "Qwen/Qwen3-ASR-0.6B",
            "sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
            FILES_BILINGUAL,
        ),
    )

    fun languageOf(language: String): String = BILINGUAL

    /** Both speech languages share the packaged Qwen3-ASR model. */
    fun recognitionLanguage(context: Context, language: String): String = BILINGUAL

    fun model(language: String): Model = MODELS.getValue(languageOf(language))

    fun files(language: String): List<ModelFile> = model(language).files

    fun directory(context: Context, language: String): File =
        File(File(context.filesDir, "voice"), "qwen3-asr-sherpa")

    // Immutable base APK. Never cache failures or retain a themed Activity's asset manager.
    @Volatile private var checkedAssets: java.lang.ref.WeakReference<android.content.res.AssetManager>? = null
    private val bundledNames = FILES_BILINGUAL.map { it.local }

    /** Check the directory before JNI: some native builds abort on a missing asset. */
    fun ensureBundled(context: Context): Boolean = try {
        val assets = context.assets
        if (checkedAssets?.get() === assets) true else {
            val names = assets.list(BUNDLED_ROOT).orEmpty()
            val tokenizer = assets.list("$BUNDLED_ROOT/tokenizer").orEmpty()
            val complete = bundledNames.all {
                if (it.startsWith("tokenizer/")) it.substringAfter('/') in tokenizer else it in names
            }
            if (complete) checkedAssets = java.lang.ref.WeakReference(assets)
            complete
        }
    } catch (_: java.io.IOException) {
        false
    }

    // A legacy tokenizer folder may remain after migration. Reject incomplete sets
    // before probing a stream or hashing hundreds of MiB of surviving model files.
    private fun complete(directory: File): Boolean = FILES_BILINGUAL.all {
        val size = File(directory, it.local).length()
        size == it.bytes || (it.local == "conv_frontend.onnx" && size == 44148281L)
    }

    private fun verified(directory: File, language: String): Boolean =
        complete(directory) && model(language).files.all {
            val file = File(directory, it.local)
            // Older installations can still fall back to their verified FP32 extraction.
            SherpaIntegrity.valid(file, it.bytes, it.sha256) ||
                (it.local == "conv_frontend.onnx" && file.length() == 44148281L &&
                    SherpaIntegrity.valid(file, 44148281L, "d22dc4423e0940e49884e903d2ea2f7e5567c14fc1aed97e4e26d6b8f208ef9e"))
        }

    /** Must run on IO; the lock also covers recognizer file opening and deletion. */
    fun installGroup(context: Context, language: String, stage: File) = modelLock.withLock {
        val target = directory(context, language)
        check(SherpaPromotion.recover(target) { verified(it, language) }) { "无法恢复语音模型" }
        check(SherpaPromotion.promote(target, stage) { verified(it, language) }) { "语音模型校验或保存失败" }
    }

    /** Cheap check only. The build verifies assets and the IO caller verifies legacy copies. */
    fun isAvailable(context: Context, language: String): Boolean = runCatching {
        if (ensureBundled(context)) return@runCatching true
        complete(directory(context, language))
    }.getOrDefault(false)

    /** Builds a recognizer for [language]; throws when its model files are missing. */
    fun createRecognizer(context: Context, language: String): OfflineRecognizer = modelLock.withLock {
        val lang = recognitionLanguage(context, language)
        val modelDir = directory(context, lang)
        // Never enter the JNI static initializer on a build whose native stack is broken: a
        // failed class initialization is sticky for the whole process, so one unlucky probe would
        // poison every later attempt until the IME restarts.
        val engine = VoiceEngineReport.snapshot()
        if (!engine.ok) {
            throw VoiceEngineLoadException("语音引擎不可用：" + engine.reason())
        }
        val available = VoiceMemoryGuard.headroom(context)
        if (!VoiceMemoryGuard.canLoad(available)) {
            throw VoiceEngineLoadException(context.getString(org.fcitx.fcitx5.android.R.string.voice_memory_retry))
        }
        val threads = VoiceStartup.threads(Runtime.getRuntime().availableProcessors(),
            VoiceMemoryGuard.conserve(available) ||
                !org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy.canPrewarm)
        fun openDisk(): OfflineRecognizer = OfflineRecognizer(null, config(modelDir.absolutePath, threads))
        try {
            BundledVoiceMigration.open(
                directory = modelDir,
                names = bundledNames,
                verified = { verified(modelDir, lang) },
                fromApk = {
                    if (!ensureBundled(context)) throw VoiceModelMissingException("内置语音模型尚未就绪")
                    val started = android.os.SystemClock.elapsedRealtime()
                    val recognizer = OfflineRecognizer(context.assets, config(BUNDLED_ROOT, threads))
                    Timber.i("Qwen3-ASR APK recognizer init ms=%d threads=%d",
                        android.os.SystemClock.elapsedRealtime() - started, threads)
                    // Probe a real stream before retiring an old extraction on upgrade.
                    if (modelDir.isDirectory && complete(modelDir)) {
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

    private fun config(directory: String, threads: Int) = OfflineRecognizerConfig().apply {
        featConfig = FeatureConfig().apply { sampleRate = 16000; featureDim = 128 }
        modelConfig = OfflineModelConfig().apply {
            numThreads = threads
            provider = "cpu"
            qwen3Asr = OfflineQwen3AsrModelConfig().apply {
                convFrontend = "$directory/conv_frontend.onnx"
                encoder = "$directory/encoder.int8.onnx"
                decoder = "$directory/decoder.int8.onnx"
                tokenizer = "$directory/tokenizer"
                maxTotalLen = 512
                maxNewTokens = 128
                temperature = 0.000001f
            }
        }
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
