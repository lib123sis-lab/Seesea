/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

import android.content.Context
import org.fcitx.fcitx5.android.data.prefs.FuzzyLearningPrefs
import java.util.concurrent.atomic.AtomicReference

/**
 * The fuzzy Pinyin pairs the keyboard is allowed to learn from the user's own corrections.
 *
 * The list is deliberately short: these are the pairs the engine already treats as "close enough",
 * and the user's typing is the only evidence that they actually prefer one spelling over the other.
 * Pairs that are fuzzy but not learnable (`f/h`, `r/l`, `ü/u/v`) stay accepted by
 * [SyllableAligner] and simply never show up here.
 */
enum class FuzzyPair(val key: String) {
    INITIAL_ZH_Z("initial_zh_z"),
    INITIAL_CH_C("initial_ch_c"),
    INITIAL_SH_S("initial_sh_s"),
    INITIAL_N_L("initial_n_l"),
    FINAL_AN_ANG("final_an_ang"),
    FINAL_EN_ENG("final_en_eng"),
    FINAL_IN_ING("final_in_ing");

    companion object {
        private val byKey: Map<String, FuzzyPair> =
            values().associateBy { it.key }

        /** Resolve a persisted [key] back to its pair; unknown keys are ignored by the parser. */
        fun of(key: String): FuzzyPair? = byKey[key]
    }
}

/** One learned counter: [count] observations whose latest evidence is [lastUsedAt]. */
data class FuzzyStat(val count: Double, val lastUsedAt: Long)

/**
 * Three-layer-style learned fuzzy memory for nine-key Pinyin: which of [FuzzyPair] the user's
 * actual commits prefer.
 *
 * The signal is the same one the learning memory already uses — the user typed `hanzhou`, then
 * picked `杭州` — so the matching works through [SyllableAligner]: coverage alone is not enough,
 * the winning path has to cross a fuzzy pair, and that pair's counter goes up by one. Counters
 * decay with [halfLifeDays] (30 days by default) so a preference that stopped being used fades back
 * to neutral instead of penalising the user's old habits forever.
 *
 * Everything is a pure `0..1` weight: [weightFor] returns `0.0` for a pair that was never seen, and
 * approaches `1.0` as the evidence accumulates ([SATURATION] decides how fast). [SyllableAligner]
 * uses it to shrink [SyllableAligner.FUZZY_PENALTY] — a learned fuzzy match becomes as good as an
 * exact match, but nothing ever turns a non-match into a match.
 *
 * State is four-column-free: tab-separated `pair<TAB>count<TAB>lastUsedAt` lines, the same style as
 * `usage.tsv` / `personal.tsv`, stored in [FuzzyLearningPrefs.KEY_STATE].
 */
class FuzzyPreference(
    private val storage: Storage? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val halfLifeDays: Double = DEFAULT_HALF_LIFE_DAYS,
    initialEnabled: Boolean = true,
) {

    /** Byte sink for the learned counters; [PrefsStorage] is the shipping implementation. */
    interface Storage {
        fun read(): String?
        fun write(content: String)
    }

    /** Shared-preferences backed storage; writes go through `apply()` so they never block a key. */
    class PrefsStorage(private val context: Context) : Storage {
        private val prefs = context.applicationContext
            .getSharedPreferences(FuzzyLearningPrefs.PREFS, Context.MODE_PRIVATE)

        override fun read(): String? = prefs.getString(FuzzyLearningPrefs.KEY_STATE, null)

        override fun write(content: String) {
            prefs.edit().putString(FuzzyLearningPrefs.KEY_STATE, content).apply()
        }
    }

    /** Master switch; when turned off the counters are kept but no new evidence is recorded. */
    @Volatile
    var enabled: Boolean = initialEnabled

    private val lock = Any()
    private val counts = HashMap<FuzzyPair, Double>()
    private val lastUsed = HashMap<FuzzyPair, Long>()
    private var loaded = false
    private var lastObservation: String? = null

    /**
     * Record that the user committed [committedText] after typing [typedCode].
     *
     * Returns how many pairs were credited. Exact readings credit nothing, a commit that does not
     * cover the run credits nothing, and repeating the same commit for the same code is a no-op —
     * a double callback must not double the evidence.
     */
    fun observeTyped(
        typedCode: String,
        committedText: String,
        readings: SyllableAligner.ReadingSource = SyllableAligner.HANDWRITING,
        nowMs: Long = clock(),
    ): Int {
        if (!enabled) return 0
        if (typedCode.isBlank() || committedText.isEmpty()) return 0
        val normalized = SyllableAligner.normalizeInput(typedCode) ?: return 0
        val alignment = SyllableAligner.align(typedCode, committedText, readings)
        if (!alignment.isAligned) return 0
        val pairs = alignment.fuzzyPairs.distinct()
        if (pairs.isEmpty()) return 0
        val signature = normalized + '\u0000' + committedText
        synchronized(lock) {
            if (signature == lastObservation) return 0
            ensureLoadedLocked()
            for (pair in pairs) {
                val decayed = decayedLocked(pair, nowMs)
                counts[pair] = (decayed + 1.0).coerceAtMost(MAX_COUNT)
                lastUsed[pair] = nowMs
            }
            lastObservation = signature
            persistLocked()
        }
        return pairs.size
    }

    /** Convenience overload for callers that already hold a per-character reading map. */
    fun observeTyped(
        typedCode: String,
        committedText: String,
        readings: Map<Char, List<String>>,
        nowMs: Long = clock(),
    ): Int = observeTyped(
        typedCode,
        committedText,
        SyllableAligner.ReadingSource { char -> readings[char]?.takeIf { it.isNotEmpty() } },
        nowMs,
    )

    /** Learned preference for one pair, `0.0` when unseen, approaching `1.0` with evidence. */
    fun weightFor(pair: FuzzyPair, nowMs: Long = clock()): Double = synchronized(lock) {
        ensureLoadedLocked()
        val decayed = decayedLocked(pair, nowMs)
        if (decayed <= 0.0) 0.0 else (decayed / (decayed + SATURATION)).coerceIn(0.0, 1.0)
    }

    /** Same as [weightFor] but keyed by the persisted [FuzzyPair.key] — the shape the aligner wants. */
    fun weightFor(key: String, nowMs: Long = clock()): Double =
        FuzzyPair.of(key)?.let { weightFor(it, nowMs) } ?: 0.0

    /**
     * Preference for one typed syllable against the syllable the user actually committed.
     * Returns `0.0` when the two are not fuzzy-related or no pair of them was ever learned.
     */
    fun weightFor(typedSyllable: String, readingSyllable: String, nowMs: Long = clock()): Double {
        val typed = SyllableAligner.normalizeReading(typedSyllable)
        val reading = SyllableAligner.normalizeReading(readingSyllable)
        if (typed.isEmpty() || reading.isEmpty()) return 0.0
        val pairs = SyllableAligner.pairsBetween(typed, reading) ?: return 0.0
        if (pairs.isEmpty()) return 0.0
        return pairs.minOf { weightFor(it, nowMs) }
    }

    /** The `(key) -> weight` lambda to hand to [SyllableAligner.alignmentPenalty]. */
    fun weightProvider(): (String) -> Double = { key -> weightFor(key) }

    /** Re-read the user-visible switch from [FuzzyLearningPrefs] after the settings page changed it. */
    fun syncEnabled(context: Context) {
        enabled = FuzzyLearningPrefs.enabled(context)
    }

    /** Raw (undecayed) counters, for tests and the learning-data export. */
    fun snapshot(): Map<FuzzyPair, FuzzyStat> = synchronized(lock) {
        ensureLoadedLocked()
        val out = LinkedHashMap<FuzzyPair, FuzzyStat>(counts.size)
        for (pair in FuzzyPair.values()) {
            val count = counts[pair] ?: continue
            if (count <= 0.0) continue
            out[pair] = FuzzyStat(count, lastUsed[pair] ?: 0L)
        }
        out
    }

    /** Decayed counters at [nowMs]; what the ranking actually sees. */
    fun decayedSnapshot(nowMs: Long = clock()): Map<FuzzyPair, Double> = synchronized(lock) {
        ensureLoadedLocked()
        val out = LinkedHashMap<FuzzyPair, Double>()
        for (pair in FuzzyPair.values()) {
            val decayed = decayedLocked(pair, nowMs)
            if (decayed > 0.0) out[pair] = decayed
        }
        out
    }

    /** Drop all evidence (settings "reset learning"), keeping the switch as it is. */
    fun clear() {
        synchronized(lock) {
            loaded = true
            counts.clear()
            lastUsed.clear()
            lastObservation = null
            persistLocked()
        }
    }

    /** Persisted form: `pair<TAB>count<TAB>lastUsedAt` lines, newest evidence first. */
    fun exportTsv(): String = synchronized(lock) {
        ensureLoadedLocked()
        FuzzyPair.values()
            .mapNotNull { pair ->
                val count = counts[pair] ?: return@mapNotNull null
                if (count <= 0.0) return@mapNotNull null
                Triple(pair, count, lastUsed[pair] ?: 0L)
            }
            .sortedWith(compareByDescending<Triple<FuzzyPair, Double, Long>> { it.third }.thenBy { it.first.key })
            .joinToString("\n") { (pair, count, ts) -> "${pair.key}\t$count\t$ts" }
    }

    /**
     * Merge another export, summing counters and keeping the newest timestamp (the same "max"
     * semantics `LearningRecords.mergeSummed` uses for `usage.tsv`). Returns the number of pairs
     * that were merged.
     */
    fun mergeTsv(content: String): Int {
        val incoming = parse(content)
        if (incoming.isEmpty()) return 0
        synchronized(lock) {
            ensureLoadedLocked()
            for ((pair, stat) in incoming) {
                val previous = counts[pair] ?: 0.0
                counts[pair] = (previous + stat.count).coerceAtMost(MAX_COUNT)
                lastUsed[pair] = maxOf(lastUsed[pair] ?: 0L, stat.lastUsedAt)
            }
            persistLocked()
        }
        return incoming.size
    }

    /** Force the counters out to the storage medium (no-op for the prefs-backed writer). */
    fun flush() {
        synchronized(lock) {
            ensureLoadedLocked()
            persistLocked()
        }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        val content = runCatching { storage?.read() }.getOrNull() ?: return
        val parsed = parse(content)
        counts.putAll(parsed.mapValues { it.value.count })
        for ((pair, stat) in parsed) lastUsed[pair] = stat.lastUsedAt
    }

    private fun parse(content: String): Map<FuzzyPair, FuzzyStat> {
        if (content.isBlank()) return emptyMap()
        val out = LinkedHashMap<FuzzyPair, FuzzyStat>()
        for (line in content.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('\t')
            if (parts.size != 3) continue
            val pair = FuzzyPair.of(parts[0].trim()) ?: continue
            val count = parts[1].trim().toDoubleOrNull()?.takeIf { it.isFinite() } ?: continue
            if (count <= 0.0) continue
            val ts = parts[2].trim().toLongOrNull() ?: 0L
            val previous = out[pair]
            out[pair] = if (previous == null) {
                FuzzyStat(count.coerceAtMost(MAX_COUNT), ts)
            } else {
                FuzzyStat(
                    (previous.count + count).coerceAtMost(MAX_COUNT),
                    maxOf(previous.lastUsedAt, ts),
                )
            }
        }
        return out
    }

    private fun decayedLocked(pair: FuzzyPair, nowMs: Long): Double {
        val count = counts[pair] ?: return 0.0
        if (count <= 0.0) return 0.0
        val last = lastUsed[pair] ?: 0L
        if (last <= 0L || halfLifeDays <= 0.0) return count
        val age = (nowMs - last).coerceAtLeast(0L)
        if (age == 0L) return count
        val halfLives = age.toDouble() / (halfLifeDays * MILLIS_PER_DAY)
        return count * Math.pow(0.5, halfLives)
    }

    private fun persistLocked() {
        val sink = storage ?: return
        val content = FuzzyPair.values()
            .mapNotNull { pair ->
                val count = counts[pair] ?: return@mapNotNull null
                if (count <= 0.0) return@mapNotNull null
                "${pair.key}\t$count\t${lastUsed[pair] ?: 0L}"
            }
            .joinToString("\n")
        runCatching { sink.write(content) }
    }

    companion object {
        /** A preference that stopped being reinforced loses half its weight in 30 days. */
        const val DEFAULT_HALF_LIFE_DAYS = 30.0

        /** Decayed count at which [weightFor] reaches half of its maximum. */
        const val SATURATION = 3.0

        const val MAX_COUNT = 10_000.0

        private const val MILLIS_PER_DAY = 86_400_000.0

        private val shared = AtomicReference<FuzzyPreference?>(null)

        /** Process-wide instance backed by [FuzzyLearningPrefs] (the keyboard's learning path). */
        fun get(context: Context): FuzzyPreference {
            shared.get()?.let { return it }
            val created = FuzzyPreference(
                storage = PrefsStorage(context),
                initialEnabled = FuzzyLearningPrefs.enabled(context),
            )
            return shared.compareAndSet(null, created).let { shared.get() ?: created }
        }

        /** Test hook: forget the process-wide instance so a fresh one can be built. */
        internal fun resetSharedForTests() {
            shared.set(null)
        }
    }
}
