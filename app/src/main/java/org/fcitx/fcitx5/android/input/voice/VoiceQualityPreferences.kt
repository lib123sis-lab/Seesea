// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.content.Context

/**
 * Persistent state for the two large optional voice packs.
 *
 * The high accuracy Chinese pack (76 MB) and the neural punctuation pack (75 MB) both allocate
 * their weights natively inside the IME process. On at least one device the high accuracy pack
 * kills the process during load with no Java stack and no tombstone, which users report as
 * "语音闪退". The high accuracy pack therefore stays off until it is downloaded; a successful
 * download enables it by default ([enableAfterDownload]) and there is no settings switch any more.
 *
 * A native crash cannot be caught in-process, so the pack also remembers an in-flight load
 * attempt. If the process dies before the load reports success, the next startup sees the stale
 * attempt and turns the high accuracy pack back off automatically instead of crash-looping. A
 * load that throws instead of killing the process is handled by [disableAfterEngineFailure],
 * which the voice panel calls before retrying with the standard model. Both paths only ever
 * downgrade to the standard model; they never silently re-enable the pack.
 */
internal object VoiceQualityPreferences {
    private const val FILE = "voice-quality"
    private const val KEY_HIGH_ACCURACY = "high-accuracy"
    private const val KEY_NEURAL_PUNCTUATION = "neural-punctuation"
    private const val KEY_HQ_ATTEMPT = "high-accuracy-attempt"
    private const val KEY_HQ_LOADED = "high-accuracy-loaded"
    private const val KEY_HQ_LAST_FAILURE = "high-accuracy-last-failure"

    fun highAccuracy(context: Context): Boolean {
        val prefs = preferences(context)
        // 判定的最后一道闸是「包是否装全」，由调用方（SherpaVoiceModels.recognitionLanguage）
        // 的 isAvailable 负责；这里只回答「策略上是否允许用高精度包」。
        return VoiceHighAccuracyPolicy.shouldUseInstalledPack(
            flagPresent = prefs.contains(KEY_HIGH_ACCURACY),
            flagValue = prefs.getBoolean(KEY_HIGH_ACCURACY, false),
            attemptInFlight = prefs.getBoolean(KEY_HQ_ATTEMPT, false),
            engineFailureRecorded = prefs.contains(KEY_HQ_LAST_FAILURE),
        )
    }

    fun autoPunctuation(context: Context): Boolean = preferences(context).getBoolean("auto-punctuation", true)

    fun setAutoPunctuation(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean("auto-punctuation", enabled).apply()
    }

    fun neuralPunctuation(context: Context): Boolean =
        preferences(context).getBoolean(KEY_NEURAL_PUNCTUATION, false)

    fun setHighAccuracy(context: Context, enabled: Boolean) {
        preferences(context).edit()
            .putBoolean(KEY_HIGH_ACCURACY, enabled)
            .putBoolean(KEY_HQ_ATTEMPT, false)
            .putBoolean(KEY_HQ_LOADED, false)
            .apply()
    }

    fun setNeuralPunctuation(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_NEURAL_PUNCTUATION, enabled).apply()
    }

    /**
     * 高精度包下载完成后默认启用（用户要求取消「高精度中文语音」开关，下载即用）。
     *
     * 用 [commit] 落盘：下载刚结束，紧接着的语音面板加载可能让进程原生崩溃，只有已落盘的
     * 开关状态才能让下次启动的 [recoverAfterHighAccuracyCrash] 把它降级。
     */
    fun enableAfterDownload(context: Context) {
        preferences(context).edit()
            .putBoolean(KEY_HIGH_ACCURACY, true)
            .putBoolean(KEY_HQ_ATTEMPT, false)
            .putBoolean(KEY_HQ_LOADED, false)
            .remove(KEY_HQ_LAST_FAILURE)
            .commit()
    }

    /** Why the pack was last disabled by the engine fallback, for diagnostics and support. */
    fun lastHighAccuracyFailure(context: Context): String? =
        preferences(context).getString(KEY_HQ_LAST_FAILURE, null)

    /**
     * Turns the pack off after a *caught* engine failure (LinkageError, OOM, native abort surfaced
     * as Error) so the next prepare can run on the standard pack instead of crash-looping.
     *
     * Uses [commit] because the panel may retry immediately in another coroutine, and records the
     * failure reason instead of dropping it on the floor.
     *
     * @return true when the pack was enabled and is now disabled; false when it was already off.
     */
    fun disableAfterEngineFailure(context: Context, reason: String): Boolean {
        val prefs = preferences(context)
        if (!prefs.getBoolean(KEY_HIGH_ACCURACY, false)) return false
        prefs.edit()
            .putBoolean(KEY_HIGH_ACCURACY, false)
            .putBoolean(KEY_HQ_ATTEMPT, false)
            .putBoolean(KEY_HQ_LOADED, false)
            .putString(KEY_HQ_LAST_FAILURE, reason.take(200))
            .commit()
        return true
    }

    /** Marks an in-flight native load; [commit] so the flag survives a process kill. */
    fun beginHighAccuracyAttempt(context: Context) {
        preferences(context).edit()
            .putBoolean(KEY_HQ_ATTEMPT, true)
            .putBoolean(KEY_HQ_LOADED, false)
            .commit()
    }

    /** The recognizer was created, so the attempt did not kill the process. */
    fun finishHighAccuracyAttempt(context: Context) {
        preferences(context).edit()
            .putBoolean(KEY_HQ_ATTEMPT, false)
            .putBoolean(KEY_HQ_LOADED, true)
            .apply()
    }

    /**
     * Called once per process start: a leftover attempt without a success means the previous load
     * killed the process. Disable the pack so the user is not stuck in a crash loop.
     *
     * @return true when the pack was just disabled because of a crash.
     */
    fun recoverAfterHighAccuracyCrash(context: Context): Boolean {
        val prefs = preferences(context)
        val decision = VoiceQualityRecovery.decide(
            attempted = prefs.getBoolean(KEY_HQ_ATTEMPT, false),
            loaded = prefs.getBoolean(KEY_HQ_LOADED, false),
        )
        when (decision) {
            HighAccuracyRecovery.NONE -> return false
            HighAccuracyRecovery.CLEAR_STALE_ATTEMPT -> {
                prefs.edit().putBoolean(KEY_HQ_ATTEMPT, false).apply()
                return false
            }
            HighAccuracyRecovery.DISABLE_AFTER_CRASH -> {
                prefs.edit()
                    .putBoolean(KEY_HQ_ATTEMPT, false)
                    .putBoolean(KEY_HQ_LOADED, false)
                    .putBoolean(KEY_HIGH_ACCURACY, false)
                    .apply()
                return true
            }
        }
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

/** How the startup recovery treats a leftover high-accuracy load attempt. */
internal enum class HighAccuracyRecovery {
    /** No attempt was in flight. */
    NONE,

    /** The load finished; drop the stale attempt marker. */
    CLEAR_STALE_ATTEMPT,

    /** The attempt never finished: the process died during the load, so disable the pack. */
    DISABLE_AFTER_CRASH,
}

/**
 * 纯逻辑放在 object 里：本工程的 internal 顶层函数对单测源集不可见（同 `unifiedChipType` 的坑），
 * object 成员则可见，测试才能直接验证三条判定。
 */
internal object VoiceQualityRecovery {
    fun decide(attempted: Boolean, loaded: Boolean): HighAccuracyRecovery = when {
        !attempted -> HighAccuracyRecovery.NONE
        loaded -> HighAccuracyRecovery.CLEAR_STALE_ATTEMPT
        else -> HighAccuracyRecovery.DISABLE_AFTER_CRASH
    }
}

/**
 * 高精度语音的启用/回退策略判定（纯逻辑，便于单测）：
 *
 * - 用户已取消「高精度中文语音」开关：高精度包下载完成即默认启用，删除该包时同步关闭。
 * - 引擎抛异常时回退标准模型；模型文件缺失不属于引擎异常，提示用户重新下载即可。
 * - 回退只能把高精度包关掉，不能借回退路径重新启用它。
 */
internal object VoiceHighAccuracyPolicy {

    /**
     * 「高精度中文语音」开关删除后，升级用户的 SharedPreferences 里可能根本没有
     * `high-accuracy` 键，读出来是 false ⇒ 高精度包装好了却永远走基础模型。
     *
     * 规则：
     * - 键存在：以用户的显式状态为准（删除开关那一刻的选择，或崩溃自愈/引擎回退写下的 false）；
     * - 键缺失：只有在没有「未完成的加载尝试」（进程在加载时被杀）和「引擎失败记录」时，
     *   才按已启用处理。真正出过问题的机器一定会留下这两条之一，因此不会重新打开崩溃源。
     */
    fun shouldUseInstalledPack(
        flagPresent: Boolean,
        flagValue: Boolean,
        attemptInFlight: Boolean,
        engineFailureRecorded: Boolean,
    ): Boolean = when {
        flagPresent -> flagValue
        attemptInFlight -> false
        engineFailureRecorded -> false
        else -> true
    }

    /** 只有高精度中文包下载完成才默认启用该模式。 */
    fun shouldEnableAfterDownload(language: String): Boolean =
        language == SherpaVoiceModels.CHINESE_HQ

    /** 删除高精度中文包时必须同步关闭，否则下一次加载会误判为「未下载」。 */
    fun shouldDisableAfterDelete(language: String): Boolean =
        language == SherpaVoiceModels.CHINESE_HQ
}

internal object VoiceHighAccuracyRisk {

    /**
     * 是否应关闭高精度包并回退到标准模型：仅限「本次确实加载了高精度包」且异常不是模型缺失。
     */
    fun shouldFallback(usesHighAccuracy: Boolean, error: Throwable?): Boolean =
        usesHighAccuracy && VoiceFailurePlan.kindOf(error) != VoiceFailureKind.MODEL_MISSING

    /** 只有成功把开关关掉才允许用标准模型重试，避免同一个崩溃源被连续加载。 */
    fun retryWithDefaultModel(disabled: Boolean): Boolean = disabled
}
