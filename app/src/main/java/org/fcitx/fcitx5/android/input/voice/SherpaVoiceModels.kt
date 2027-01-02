/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import timber.log.Timber
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** One offline SenseVoiceSmall model shared by both dictation entry points. */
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
        ModelFile("model.int8.onnx", "model.int8.onnx", 239233841L, "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"),
        ModelFile("tokens.txt", "tokens.txt", 315894L, "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"),
    )

    internal const val BUNDLED_ROOT = "voice/sensevoice"

    private val MODELS = mapOf(
        BILINGUAL to Model(
            "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17",
            "2365baeacb507f821a0c8120fcee3d484dba7a07",
            FILES_BILINGUAL,
        ),
    )

    fun languageOf(language: String): String = BILINGUAL

    /** Both speech languages share the packaged SenseVoiceSmall model. */
    fun recognitionLanguage(context: Context, language: String): String = BILINGUAL

    fun model(language: String): Model = MODELS.getValue(languageOf(language))

    fun files(language: String): List<ModelFile> = model(language).files

    fun directory(context: Context, language: String): File =
        File(File(context.filesDir, "voice"), "sensevoice-sherpa")

    // Immutable base APK. Never cache failures or retain a themed Activity's asset manager.
    @Volatile private var checkedAssets: java.lang.ref.WeakReference<android.content.res.AssetManager>? = null
    private val bundledNames = FILES_BILINGUAL.map { it.local }

    /** Check the directory before JNI: some native builds abort on a missing asset. */
    fun ensureBundled(context: Context): Boolean = try {
        val assets = context.assets
        if (checkedAssets?.get() === assets) true else {
            val names = assets.list(BUNDLED_ROOT).orEmpty()
            val complete = bundledNames.all { it in names }
            if (complete) checkedAssets = java.lang.ref.WeakReference(assets)
            complete
        }
    } catch (_: java.io.IOException) {
        false
    }

    private fun complete(directory: File) = FILES_BILINGUAL.all {
        File(directory, it.local).length() == it.bytes
    }

    private fun verified(directory: File, language: String) =
        complete(directory) && files(language).all {
            SherpaIntegrity.valid(File(directory, it.local), it.bytes, it.sha256)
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
        val hint = VoiceLanguagePolicy.recognitionHint(language)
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
        fun openDisk(): OfflineRecognizer = OfflineRecognizer(null, config(modelDir.absolutePath, threads, hint))
        try {
            BundledVoiceMigration.open(
                directory = modelDir,
                names = bundledNames,
                verified = { verified(modelDir, lang) },
                fromApk = {
                    if (!ensureBundled(context)) throw VoiceModelMissingException("内置语音模型尚未就绪")
                    val started = android.os.SystemClock.elapsedRealtime()
                    val recognizer = OfflineRecognizer(context.assets, config(BUNDLED_ROOT, threads, hint))
                    Timber.i("SenseVoiceSmall APK recognizer init ms=%d threads=%d",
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

    private fun config(directory: String, threads: Int, hint: String) = OfflineRecognizerConfig().apply {
        featConfig = FeatureConfig().apply { sampleRate = 16000; featureDim = 80 }
        modelConfig = OfflineModelConfig().apply {
            numThreads = threads
            provider = "cpu"
            tokens = "$directory/tokens.txt"
            senseVoice = OfflineSenseVoiceModelConfig().apply {
                model = "$directory/model.int8.onnx"
                language = hint
                useInverseTextNormalization = true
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
