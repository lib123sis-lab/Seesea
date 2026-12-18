/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.prefs

import android.content.Context
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.ranking.PredictionOptions

/**
 * Toggles owned by the nine-key feature (FUN-1 / PWR-3).
 *
 * Flags are cached in-process and only re-read when the settings screen changes them.
 */
object NineKeyPrefs {
    private const val FILE = "input-tools"
    private const val KEY_SENTENCE_CANDIDATES = "nine_key_sentence_candidates"
    private const val KEY_DEFER_PREWARM = "nine_key_deferred_prewarm"
    private const val KEY_DIRECT_DIGITS = "nine_key_direct_digits"
    private const val KEY_FUZZY = "nine_key_fuzzy"
    private const val KEY_SIDE_COLUMN_MODE = "nine_key_side_column_mode"
    private const val KEY_SHARDED_ALL = "nine_key_sharded_all"
    private const val KEY_SPLIT_ALTERNATIVES = "nine_key_split_alternatives"
    private const val KEY_NEXT_WORD_PREDICTION = "nine_key_next_word_prediction"
    private const val KEY_ASSOCIATIVE_SUGGESTIONS = "nine_key_associative_suggestions"
    private const val KEY_EXPANDED_DENSITY = "nine_key_expanded_density"
    private const val KEY_DP_SENTENCES = "nine_key_dp_sentences"

    /** S4-5: expanded grid density, applied immediately by [ExpandedCandidateLayout.applyDensity]. */
    enum class ExpandedDensity(val value: String, val columns: Int, val rowHeightDp: Int) {
        COMFORTABLE("comfortable", 3, 44),
        COMPACT("compact", 4, 36);

        companion object {
            fun from(raw: String?): ExpandedDensity =
                values().firstOrNull { it.value == raw } ?: COMFORTABLE
        }
    }

    /** J: what the left column shows while composing. */
    enum class SideColumnMode(val value: String) {
        AUTO("auto"),
        SYMBOLS("symbols"),
        SEGMENTS("segments");

        companion object {
            fun from(raw: String?): SideColumnMode =
                values().firstOrNull { it.value == raw } ?: AUTO
        }
    }

    @Volatile
    private var sentenceCandidatesCache: Boolean? = null

    @Volatile
    private var deferPrewarmCache: Boolean? = null

    @Volatile
    private var directDigitsCache: Boolean? = null

    @Volatile
    private var fuzzyCache: Boolean? = null

    @Volatile
    private var shardedAllCache: Boolean? = null

    @Volatile
    private var splitAlternativesCache: Boolean? = null

    @Volatile
    private var dpSentencesCache: Boolean? = null

    @Volatile
    private var expandedDensityCache: ExpandedDensity? = null

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** FUN-1: append locally composed phrase/sentence candidates for long digit runs. */
    fun sentenceCandidates(context: Context): Boolean =
        sentenceCandidatesCache ?: prefs(context)
            .getBoolean(KEY_SENTENCE_CANDIDATES, true)
            .also { sentenceCandidatesCache = it }

    fun setSentenceCandidates(context: Context, enabled: Boolean) {
        sentenceCandidatesCache = enabled
        prefs(context).edit().putBoolean(KEY_SENTENCE_CANDIDATES, enabled).apply()
    }

    /**
     * PWR-3: when enabled, the shipped tables are not parsed as soon as the keyboard is shown;
     * a JobScheduler job loads them while charging/idle and the first digit falls back to an
     * on-demand background load. Default off so a normal keyboard session keeps the E1 behaviour.
     */
    fun deferPrewarm(context: Context): Boolean =
        deferPrewarmCache ?: prefs(context)
            .getBoolean(KEY_DEFER_PREWARM, false)
            .also { deferPrewarmCache = it }

    /** 清单 8：t9-all 按需分片（默认开）。关掉后回退到全量解析，常驻约 40 MiB。 */
    fun shardedAll(context: Context): Boolean =
        shardedAllCache ?: prefs(context)
            .getBoolean(KEY_SHARDED_ALL, true)
            .also { shardedAllCache = it }

    fun setShardedAll(context: Context, enabled: Boolean) {
        shardedAllCache = enabled
        prefs(context).edit().putBoolean(KEY_SHARDED_ALL, enabled).apply()
    }

    /**
     * A6：展开窗标题里并列展示同码的多条音节切分（最多 3 条）。默认开；
     * 关掉后只显示键盘选中的那条切分，节省一次 DP。
     */
    fun splitAlternatives(context: Context): Boolean =
        splitAlternativesCache ?: prefs(context)
            .getBoolean(KEY_SPLIT_ALTERNATIVES, true)
            .also { splitAlternativesCache = it }

    fun setSplitAlternatives(context: Context, enabled: Boolean) {
        splitAlternativesCache = enabled
        prefs(context).edit().putBoolean(KEY_SPLIT_ALTERNATIVES, enabled).apply()
    }

    // Both post-commit sources follow one choice. Preserve an explicit legacy setting.
    internal fun predictionOptions(context: Context): PredictionOptions {
        val storage = prefs(context)
        val nine = AppPrefs.getInstance().internal.nineKeyKeyboard.getValue()
        val enabled = storage.getBoolean(KEY_NEXT_WORD_PREDICTION,
            storage.getBoolean(KEY_ASSOCIATIVE_SUGGESTIONS, !nine))
        return PredictionOptions(nine, enabled, enabled)
    }

    fun nextWordPrediction(context: Context): Boolean = predictionOptions(context).next

    fun setNextWordPrediction(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_NEXT_WORD_PREDICTION, enabled)
            .remove(KEY_ASSOCIATIVE_SUGGESTIONS).apply()
    }

    /**
     * 二.8：整串数字用 DP 切分后给出的「整句候选」，排在逐词候选之前（最多 3 条）。默认开；
     * 关掉后候选条只保留逐词结果，不再跑整句 DP。发布路径由
     * [org.fcitx.fcitx5.android.input.keyboard.NineKeySentenceKeyboard] 读取本开关。
     */
    fun dpSentences(context: Context): Boolean =
        dpSentencesCache ?: prefs(context)
            .getBoolean(KEY_DP_SENTENCES, true)
            .also { dpSentencesCache = it }

    fun setDpSentences(context: Context, enabled: Boolean) {
        dpSentencesCache = enabled
        prefs(context).edit().putBoolean(KEY_DP_SENTENCES, enabled).apply()
    }

    fun expandedDensity(context: Context): ExpandedDensity =
        expandedDensityCache ?: ExpandedDensity.from(
            prefs(context).getString(KEY_EXPANDED_DENSITY, null)
        ).also { expandedDensityCache = it }

    fun setExpandedDensity(context: Context, density: ExpandedDensity) {
        expandedDensityCache = density
        prefs(context).edit().putString(KEY_EXPANDED_DENSITY, density.value).apply()
    }

    fun setDeferPrewarm(context: Context, enabled: Boolean) {
        deferPrewarmCache = enabled
        prefs(context).edit().putBoolean(KEY_DEFER_PREWARM, enabled).apply()
    }

    /**
     * PLAN3 #13: digit keys type their number instead of feeding the T9 decoder.
     *
     * Useful for passwords, codes, phone numbers and mixed Chinese text where the user does not
     * want a candidate strip at all. Default off so normal typing keeps the decoder.
     */
    fun directDigits(context: Context): Boolean =
        directDigitsCache ?: prefs(context)
            .getBoolean(KEY_DIRECT_DIGITS, false)
            .also { directDigitsCache = it }

    fun setDirectDigits(context: Context, enabled: Boolean) {
        directDigitsCache = enabled
        prefs(context).edit().putBoolean(KEY_DIRECT_DIGITS, enabled).apply()
    }

    /**
     * Step ④: accept fuzzy pinyin initials (n/l, f/h) and fuzzy finals when ranking candidates.
     * Default on; the toggle has no dedicated UI row yet, so it is a preference-only switch.
     */
    fun fuzzy(context: Context): Boolean =
        fuzzyCache ?: prefs(context)
            .getBoolean(KEY_FUZZY, true)
            .also { fuzzyCache = it }

    fun setFuzzy(context: Context, enabled: Boolean) {
        fuzzyCache = enabled
        prefs(context).edit().putBoolean(KEY_FUZZY, enabled).apply()
    }

    /**
     * J: left-column mode. AUTO keeps the historical behaviour (symbols when idle, splits while
     * composing); SYMBOLS always keeps the punctuation column; SEGMENTS shows splits whenever
     * there is a digit run and falls back to symbols when idle.
     *
     * There is no dedicated settings fragment for the nine-key column yet, so this is a
     * preference-only switch exposed for the settings migration.
     */
    @Volatile
    private var sideColumnModeCache: SideColumnMode? = null

    fun sideColumnMode(context: Context): SideColumnMode =
        sideColumnModeCache ?: SideColumnMode.from(
            prefs(context).getString(KEY_SIDE_COLUMN_MODE, SideColumnMode.AUTO.value)
        ).also { sideColumnModeCache = it }

    fun setSideColumnMode(context: Context, mode: SideColumnMode) {
        sideColumnModeCache = mode
        prefs(context).edit().putString(KEY_SIDE_COLUMN_MODE, mode.value).apply()
    }
}
