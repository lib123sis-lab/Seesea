/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.telemetry

import android.content.Context
import android.content.Context.MODE_PRIVATE
import android.net.Uri
import org.fcitx.fcitx5.android.data.ranking.LearningMemory
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Which candidate layer produced the committed text. The layer is the only provenance we keep —
 * never the text itself, never the host package name.
 */
enum class TelemetryLayer {
    ENGINE, LEARNED, CONTACT, CLIPBOARD, EMOJI, OTHER,

    /** Whole-sentence engine candidates (九键整句 / 26 键 sentence layer). */
    SENTENCE;

    companion object {
        /** Lenient name lookup: unknown or legacy names fall back to [OTHER]. */
        fun of(name: String): TelemetryLayer =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: OTHER
    }
}

/**
 * One commit decision.
 *
 * Privacy: this record stores **lengths and indexes only**. [preeditLength] and
 * [topCandidateLength] are character counts, [chosenIndex] is the 0-based position of the candidate
 * the user picked (-1 when the commit did not come from a candidate tap), and [committedLength] is
 * the character count of what was committed. No text, no host app name, no timestamps of the host.
 */
data class TelemetryEvent(
    val timestamp: Long,
    val preeditLength: Int,
    val topCandidateLength: Int,
    val chosenIndex: Int,
    val layer: TelemetryLayer,
    val committedLength: Int,
    val autoCorrected: Boolean,
) {
    val picked: Boolean get() = chosenIndex >= 0
}

/** Aggregates computed from the retained window of [InputTelemetry]. */
data class TelemetrySummary(
    val events: Int,
    val picks: Int,
    val topOnePicks: Int,
    /** topOnePicks / picks, 0.0 when nothing has been picked yet. */
    val topOneRate: Double,
    /** Mean 0-based rank of the picked candidate, 0.0 when nothing has been picked yet. */
    val averageRank: Double,
    val averagePreeditLength: Double,
    val averageCommittedLength: Double,
    val autocorrectRate: Double,
    val byLayer: Map<TelemetryLayer, Int>,
) {
    val isNotEmpty: Boolean get() = events > 0
}

/**
 * Persistence seam. Kept as an interface so JVM unit tests can use an in-memory store and never
 * touch the file system.
 */
interface TelemetryStore {
    /** Appends already formatted TSV lines. */
    fun append(lines: List<String>)

    /** Atomically replaces the whole file (used only for ring-buffer compaction). */
    fun replace(lines: List<String>)

    fun readLines(): List<String>

    fun clear()
}

/** Appends to `<filesDir>/telemetry/events.tsv`. */
class FileTelemetryStore(private val file: File) : TelemetryStore {

    override fun append(lines: List<String>) {
        if (lines.isEmpty()) return
        file.parentFile?.mkdirs()
        file.appendText(buildString { lines.forEach { append(it).append('\n') } })
    }

    override fun replace(lines: List<String>) {
        LearningMemory.FileStorage(file).writeBuffered { out ->
            for (line in lines) out.append(line).append('\n')
        }
    }

    override fun readLines(): List<String> =
        if (!file.isFile) emptyList() else file.readLines()

    override fun clear() {
        val temporary = File(file.parentFile, file.name + ".tmp")
        check(!temporary.exists() || temporary.delete()) { "Unable to remove temporary telemetry log" }
        check(!file.exists() || file.delete()) { "Unable to remove telemetry log" }
    }
}

/**
 * Local, opt-out input telemetry.
 *
 * Lives in memory as a ring buffer of at most [MAX_EVENTS] events and mirrors them to a TSV file in
 * batches on a single background thread. It exists so candidate ranking can be tuned against real
 * usage; it never records the composed text, the committed text or the host application.
 *
 * All public methods are safe to call from any thread; the in-memory state is guarded by [lock] and
 * file writes are serialized by the injected dispatcher (single-thread executor in production).
 */
class InputTelemetry(
    private val store: TelemetryStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val enabled: () -> Boolean = { true },
    private val capacity: Int = MAX_EVENTS,
    private val batchSize: Int = BATCH_SIZE,
    private val dispatcher: (() -> Unit) -> Unit = { it() },
) {

    init {
        require(capacity > 0) { "capacity must be positive" }
        require(batchSize > 0) { "batchSize must be positive" }
    }

    private val lock = Any()
    // Disk operations are ordered separately so recording a tap never waits for an append.
    // When both are needed, acquire ioLock before lock.
    private val ioLock = Any()
    private val ring = ArrayDeque<TelemetryEvent>()
    private val pending = ArrayList<String>()
    private val batches = ArrayDeque<List<String>>()

    /** Loaded lazily: the settings page and the IME both read the same instance. */
    private var loaded = false

    /** Number of lines currently believed to be in [store]; drives compaction. */
    private var persistedLines = 0

    /** Invalidates derived rankings after any ring mutation, including a full-ring replacement. */
    private var dataRevision = 0L
    private var feedbackCache: Pair<Long, TelemetryFeedbackRanker>? = null

    // ---------------------------------------------------------------- recording

    /**
     * Records a commit decision. Cheap: appends to the ring buffer and only schedules a flush when
     * a full batch has accumulated. A no-op when telemetry is disabled.
     */
    fun record(event: TelemetryEvent) {
        if (!enabled()) return
        val shouldSchedule = synchronized(lock) {
            ensureLoadedLocked()
            ring.addLast(event)
            while (ring.size > capacity) ring.removeFirst()
            dataRevision++
            pending += event.toTsv()
            if (pending.size >= batchSize) {
                queuePendingLocked()
                true
            } else false
        }
        if (shouldSchedule) dispatcher { drainBatches() }
    }

    /** Convenience overload for call sites that only have raw counters. */
    fun record(
        preeditLength: Int,
        topCandidateLength: Int,
        chosenIndex: Int,
        layer: TelemetryLayer,
        committedLength: Int,
        autoCorrected: Boolean = false,
    ) = record(
        TelemetryEvent(
            timestamp = clock(),
            preeditLength = preeditLength,
            topCandidateLength = topCandidateLength,
            chosenIndex = chosenIndex,
            layer = layer,
            committedLength = committedLength,
            autoCorrected = autoCorrected,
        )
    )

    /**
     * Writes everything still buffered, synchronously on the calling thread. Called when the IME
     * hides or when the settings page wants to show current numbers.
     */
    fun flush() {
        synchronized(lock) { queuePendingLocked() }
        drainBatches()
    }

    private fun queuePendingLocked() {
        if (pending.isEmpty()) return
        batches.addLast(pending.toList())
        pending.clear()
    }

    // ---------------------------------------------------------------- querying

    fun summary(sinceMillis: Long = Long.MIN_VALUE): TelemetrySummary {
        val snapshot = synchronized(lock) {
            ensureLoadedLocked()
            ring.toList()
        }
        return summarize(snapshot.filter { it.timestamp >= sinceMillis })
    }

    /** Exports header + summary + every retained event as TSV. */
    fun export(writer: Appendable) {
        val snapshot = synchronized(lock) {
            ensureLoadedLocked()
            ring.toList()
        }
        val summary = summarize(snapshot)
        writer.append(HEADER_COMMENT).append('\n')
        writer.append("# events=").append(summary.events.toString())
            .append(" picks=").append(summary.picks.toString())
            .append(" top1Rate=").append(formatDouble(summary.topOneRate, 4))
            .append(" avgRank=").append(formatDouble(summary.averageRank, 4))
            .append('\n')
        writer.append(TSV_HEADER).append('\n')
        snapshot.forEach { writer.append(it.toTsv()).append('\n') }
    }

    /** Backup runs on the IO dispatcher. Persist all decisions in the snapshot before returning. */
    fun exportBytes(): ByteArray {
        val bytes = buildString { export(this) }.toByteArray(Charsets.UTF_8)
        flush()
        return bytes
    }

    /**
     * Merges a document previously produced by [export]. Duplicate events are dropped and the
     * ring keeps the newest [capacity] entries; the merged state replaces the on-disk log so a
     * restored archive does not double-count. Returns the number of newly added events.
     */
    fun merge(document: String): Int {
        val incoming = document.lineSequence().mapNotNull { parseTsv(it) }.toList()
        if (incoming.isEmpty()) return 0
        return synchronized(ioLock) {
            val addedCount: Int
            val queued: Int
            val revision: Long
            val merged = synchronized(lock) {
                ensureLoadedLocked()
                val present = ring.mapTo(HashSet()) { it.toTsv() }
                val added = incoming.filter { present.add(it.toTsv()) }
                if (added.isEmpty()) return 0
                addedCount = added.size
                // Keep all pending lines retryable if the replacement fails. New taps during
                // IO land in separate batches and must survive a successful merge as well.
                queuePendingLocked()
                queued = batches.size
                revision = dataRevision
                (ring + added).sortedBy { it.timestamp }.takeLast(capacity)
            }
            store.replace(merged.map { it.toTsv() })
            synchronized(lock) {
                val additional = (dataRevision - revision).coerceAtMost(capacity.toLong()).toInt()
                val recent = ring.takeLast(additional)
                ring.clear()
                ring.addAll(merged.takeLast(capacity - additional))
                ring.addAll(recent)
                repeat(queued) { batches.removeFirst() }
                persistedLines = merged.size
                dataRevision++
            }
            addedCount
        }
    }

    // ---------------------------------------------------------------- lifecycle

    fun clear() {
        synchronized(ioLock) {
            synchronized(lock) {
                // Keep the prior state intact if the on-disk log could not be removed.
                store.clear()
                dataRevision++
                ring.clear()
                pending.clear()
                batches.clear()
                loaded = true
                persistedLines = 0
            }
        }
    }

    /** Total number of events currently retained in memory (test/diagnostic hook). */
    internal fun retainedCount(): Int = synchronized(lock) {
        ensureLoadedLocked()
        ring.size
    }

    /**
     * Read-only ranking prior derived from the retained events (item: 统计闭环进排序).
     *
     * The snapshot is rebuilt only when the retained events change, so the candidate layer can
     * call it per keystroke without re-aggregating the ring. It never writes and never touches the
     * store; [TelemetryFeedbackRanker] only looks at layer names, 0-based pick positions and how many
     * candidates were left unpicked.
     */
    fun feedbackRanker(): TelemetryFeedbackRanker {
        while (true) {
            val (revision, snapshot) = synchronized(lock) {
                ensureLoadedLocked()
                val cached = feedbackCache
                if (cached != null && cached.first == dataRevision) return cached.second
                dataRevision to ring.toList()
            }
            val built = TelemetryFeedbackRanker.build(snapshot)
            synchronized(lock) {
                if (revision == dataRevision) {
                    feedbackCache = revision to built
                    return built
                }
            }
        }
    }

    // ---------------------------------------------------------------- internals

    private fun drainBatches() {
        synchronized(ioLock) {
            while (true) {
                val batch = synchronized(lock) { batches.removeFirstOrNull() } ?: return
                if (runCatching { store.append(batch) }.isFailure) continue
                val needsCompaction = synchronized(lock) {
                    persistedLines += batch.size
                    persistedLines > capacity
                }
                if (needsCompaction) compactPersistedLocked()
            }
        }
    }

    /**
     * Compact only already-persisted events, under ioLock. Pending and queued records remain
     * untouched and will be appended in their own turn without holding the input-state lock.
     */
    private fun compactPersistedLocked() {
        val compacted = runCatching {
            store.readLines().mapNotNull(::parseTsv).takeLast(capacity).map { it.toTsv() }
        }.getOrNull() ?: return
        if (runCatching { store.replace(compacted) }.isSuccess)
            synchronized(lock) { persistedLines = compacted.size }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        val lines = runCatching { store.readLines() }.getOrDefault(emptyList())
        persistedLines = lines.size
        for (line in lines) {
            val event = parseTsv(line) ?: continue
            ring.addLast(event)
            while (ring.size > capacity) ring.removeFirst()
        }
    }

    companion object {
        /** Hard cap on the retained ring buffer. */
        const val MAX_EVENTS = 20_000

        /** Events buffered before a background flush is scheduled. */
        const val BATCH_SIZE = 32

        internal const val PREFS_NAME = "input-telemetry"
        const val PREF_ENABLED = "input_telemetry_enabled"
        const val EXPORT_MIME = "text/tab-separated-values"
        internal const val DIRECTORY = "telemetry"
        internal const val FILE_NAME = "events.tsv"

        internal const val HEADER_COMMENT = "# fcitx5-android input telemetry v1"
        internal const val TSV_HEADER =
            "timestamp\tpreedit_length\ttop_candidate_length\tchosen_index\tlayer\tcommitted_length\tauto_corrected"

        @Volatile
        private var instance: InputTelemetry? = null

        @Volatile
        private var ioExecutor: ExecutorService? = null

        fun get(context: Context): InputTelemetry {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: build(context.applicationContext).also { instance = it }
            }
        }

        private fun build(context: Context): InputTelemetry =
            InputTelemetry(
                store = FileTelemetryStore(file(context)),
                clock = System::currentTimeMillis,
                enabled = { isEnabled(context) },
                dispatcher = { task -> executor().execute(task) },
            )

        private fun executor(): ExecutorService =
            ioExecutor ?: synchronized(this) {
                ioExecutor ?: Executors.newSingleThreadExecutor { runnable ->
                    Thread(runnable, "input-telemetry-io").apply { isDaemon = true }
                }.also { ioExecutor = it }
            }

        fun file(context: Context): File =
            File(File(context.filesDir, DIRECTORY), FILE_NAME)

        fun isEnabled(context: Context): Boolean =
            prefs(context).getBoolean(PREF_ENABLED, true)

        fun setEnabled(context: Context, enabled: Boolean) {
            prefs(context).edit().putBoolean(PREF_ENABLED, enabled).apply()
            if (!enabled) runCatching { get(context).flush() }
        }

        /**
         * Snapshot handed to the regular data export archive, or null when the user turned
         * collection off (then there is nothing worth carrying in a backup either).
         */
        fun exportSnapshot(context: Context): ByteArray? {
            if (!isEnabled(context)) return null
            return runCatching {
                get(context).let { telemetry -> telemetry.takeIf { it.retainedCount() > 0 }?.exportBytes() }
            }.getOrNull()
        }

        /** Merges a snapshot restored from a backup archive; returns newly added events. */
        fun restoreSnapshot(context: Context, bytes: ByteArray): Int =
            runCatching { get(context).merge(bytes.toString(Charsets.UTF_8)) }.getOrDefault(0)

        /** Writes the current export into [uri]. Blocking; call from an IO dispatcher. */
        fun exportTo(context: Context, uri: Uri): Boolean = runCatching {
            val text = buildString { get(context).export(this) }
            context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
            } ?: return false
            true
        }.getOrDefault(false)

        private fun prefs(context: Context) =
            context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
    }
}

// ------------------------------------------------------------------ TSV helpers

internal fun TelemetryEvent.toTsv(): String = buildString {
    append(timestamp).append('\t')
    append(preeditLength).append('\t')
    append(topCandidateLength).append('\t')
    append(chosenIndex).append('\t')
    append(layer.name).append('\t')
    append(committedLength).append('\t')
    append(if (autoCorrected) '1' else '0')
}

/** Returns null for headers, comments and any malformed line (a truncated tail must not throw). */
internal fun parseTsv(line: String): TelemetryEvent? {
    if (line.isEmpty() || line.startsWith('#')) return null
    val parts = line.split('\t')
    if (parts.size < 7) return null
    val timestamp = parts[0].toLongOrNull() ?: return null
    val preeditLength = parts[1].toIntOrNull() ?: return null
    val topCandidateLength = parts[2].toIntOrNull() ?: return null
    val chosenIndex = parts[3].toIntOrNull() ?: return null
    val layer = TelemetryLayer.entries.firstOrNull { it.name == parts[4] } ?: return null
    val committedLength = parts[5].toIntOrNull() ?: return null
    val autoCorrected = when (parts[6]) {
        "1" -> true
        "0" -> false
        else -> return null
    }
    return TelemetryEvent(
        timestamp = timestamp,
        preeditLength = preeditLength,
        topCandidateLength = topCandidateLength,
        chosenIndex = chosenIndex,
        layer = layer,
        committedLength = committedLength,
        autoCorrected = autoCorrected,
    )
}

internal fun summarize(events: List<TelemetryEvent>): TelemetrySummary {
    if (events.isEmpty()) {
        return TelemetrySummary(
            events = 0,
            picks = 0,
            topOnePicks = 0,
            topOneRate = 0.0,
            averageRank = 0.0,
            averagePreeditLength = 0.0,
            averageCommittedLength = 0.0,
            autocorrectRate = 0.0,
            byLayer = emptyMap(),
        )
    }
    var picks = 0
    var topOnePicks = 0
    var rankSum = 0L
    var preeditSum = 0L
    var committedSum = 0L
    var autocorrected = 0
    val byLayer = LinkedHashMap<TelemetryLayer, Int>()
    for (event in events) {
        if (event.picked) {
            picks++
            if (event.chosenIndex == 0) topOnePicks++
            rankSum += event.chosenIndex
        }
        preeditSum += event.preeditLength
        committedSum += event.committedLength
        if (event.autoCorrected) autocorrected++
        byLayer[event.layer] = (byLayer[event.layer] ?: 0) + 1
    }
    val total = events.size
    return TelemetrySummary(
        events = total,
        picks = picks,
        topOnePicks = topOnePicks,
        topOneRate = if (picks == 0) 0.0 else topOnePicks.toDouble() / picks,
        averageRank = if (picks == 0) 0.0 else rankSum.toDouble() / picks,
        averagePreeditLength = preeditSum.toDouble() / total,
        averageCommittedLength = committedSum.toDouble() / total,
        autocorrectRate = autocorrected.toDouble() / total,
        byLayer = byLayer.toList().sortedByDescending { it.second }.toMap(),
    )
}

private fun formatDouble(value: Double, digits: Int): String =
    String.format(java.util.Locale.ROOT, "%.${digits}f", value)

/**
 * Read-only, per-layer ranking prior derived from the retained [TelemetryEvent]s
 * (item「输入统计闭环进排序」).
 *
 * For each layer it answers one question: *when this layer produced the committed candidate, where
 * in the strip did the user actually tap?* A layer whose picks concentrate on the first chip is
 * trusted a little more; a layer whose candidates are routinely passed over is trusted a little
 * less. The result is deliberately tiny (|prior| <= [MAX_PRIOR]) so it can nudge a score without
 * ever overriding the frequency/context/alignment terms, and it is smoothed by the sample count so
 * one lucky tap cannot move anything.
 *
 * Privacy: only layer names, 0-based positions and counts are read. No text, no package names, no
 * timestamps leave this class and nothing here writes to the store.
 */
class TelemetryFeedbackRanker private constructor(
    private val stats: Map<TelemetryLayer, LayerStats>,
) {

    /** True when no layer has any event to learn from. */
    val isEmpty: Boolean get() = stats.isEmpty()

    /** Samples retained for [layer] (capped at [MAX_SAMPLES_PER_LAYER]); 0 when unknown. */
    fun samples(layer: String): Int = stats[TelemetryLayer.of(layer)]?.samples ?: 0

    /**
     * Prior for a whole layer, in `[-MAX_PRIOR, MAX_PRIOR]`.
     *
     * `+[WEIGHT_TOP1]` per top-1 pick, `+[WEIGHT_TOP2]` per top-2 pick, `-[WEIGHT_UNPICKED]` per
     * commit that never touched a candidate, all divided by the layer's samples and scaled by
     * `samples / (samples + [SMOOTHING_SAMPLES])`. `0.0` for a layer without events.
     */
    fun prior(layer: String): Double {
        val layerStats = stats[TelemetryLayer.of(layer)] ?: return 0.0
        val samples = layerStats.samples
        if (samples <= 0) return 0.0
        val raw = (
            WEIGHT_TOP1 * layerStats.at(0) +
                WEIGHT_TOP2 * layerStats.at(1) +
                WEIGHT_UNPICKED * layerStats.unpicked
            ) / samples
        return (raw * reliability(samples)).coerceIn(-MAX_PRIOR, MAX_PRIOR)
    }

    /**
     * Prior for one strip position of a layer, in `[-MAX_PRIOR, MAX_PRIOR]`.
     *
     * Compares the observed pick share of [position] with a flat prior over
     * [MAX_TRACKED_POSITIONS] slots, so a position the user actually taps gains and a slot that is
     * routinely skipped loses. This is the hook the candidate layer uses when it knows the engine
     * index of a candidate; [prior] remains the layer-wide scalar for callers that do not.
     */
    fun positionPrior(layer: String, position: Int): Double {
        if (position < 0) return 0.0
        val layerStats = stats[TelemetryLayer.of(layer)] ?: return 0.0
        val samples = layerStats.samples
        if (samples <= 0) return 0.0
        val slot = if (position < MAX_TRACKED_POSITIONS) position else MAX_TRACKED_POSITIONS - 1
        val share = layerStats.at(slot).toDouble() / samples
        val flat = 1.0 / MAX_TRACKED_POSITIONS
        return (POSITION_SCALE * (share - flat) * reliability(samples))
            .coerceIn(-MAX_PRIOR, MAX_PRIOR)
    }

    /** Smoothed `P(chosen position == [position])` for [layer], in `0.0..1.0`. */
    fun positionRate(layer: String, position: Int): Double {
        if (position < 0) return 0.0
        val layerStats = stats[TelemetryLayer.of(layer)] ?: return 0.0
        val samples = layerStats.samples
        if (samples <= 0) return 0.0
        val slot = if (position < MAX_TRACKED_POSITIONS) position else MAX_TRACKED_POSITIONS - 1
        return layerStats.at(slot).toDouble() / samples * reliability(samples)
    }

    private fun reliability(samples: Int): Double =
        samples / (samples + SMOOTHING_SAMPLES)

    /** Counts kept per layer; never larger than [MAX_SAMPLES_PER_LAYER]. */
    internal class LayerStats(
        var samples: Int = 0,
        val positions: IntArray = IntArray(MAX_TRACKED_POSITIONS),
        var unpicked: Int = 0,
    ) {
        fun at(position: Int): Int = positions[position.coerceIn(0, positions.size - 1)]
    }

    companion object {
        /** Weight of one top-1 tap. */
        const val WEIGHT_TOP1 = 0.10

        /** Weight of one top-2 tap. */
        const val WEIGHT_TOP2 = 0.04

        /** Weight of one commit that never tapped a candidate. */
        const val WEIGHT_UNPICKED = -0.02

        /** Hard bound on any prior this class returns. */
        const val MAX_PRIOR = 0.15

        /** Sample count that halves the raw signal; keeps a handful of taps quiet. */
        const val SMOOTHING_SAMPLES = 40.0

        /** Per-layer sample cap: older taps stop mattering once a layer gets busy. */
        const val MAX_SAMPLES_PER_LAYER = 5_000

        /** Number of strip positions tracked individually. */
        const val MAX_TRACKED_POSITIONS = 6

        /** Scales the position-share deviation into prior units. */
        const val POSITION_SCALE = 0.6

        /** Aggregate [events] (newest last) into a read-only prior snapshot. */
        internal fun build(events: List<TelemetryEvent>): TelemetryFeedbackRanker {
            val buckets = HashMap<TelemetryLayer, ArrayDeque<TelemetryEvent>>()
            for (event in events) {
                val bucket = buckets.getOrPut(event.layer) { ArrayDeque() }
                bucket.addLast(event)
                while (bucket.size > MAX_SAMPLES_PER_LAYER) bucket.removeFirst()
            }
            if (buckets.isEmpty()) return TelemetryFeedbackRanker(emptyMap())
            val stats = HashMap<TelemetryLayer, LayerStats>(buckets.size)
            for ((layer, bucket) in buckets) {
                val layerStats = LayerStats()
                for (event in bucket) {
                    layerStats.samples++
                    val index = event.chosenIndex
                    if (index < 0) {
                        layerStats.unpicked++
                    } else if (index < MAX_TRACKED_POSITIONS) {
                        layerStats.positions[index]++
                    }
                }
                stats[layer] = layerStats
            }
            return TelemetryFeedbackRanker(stats)
        }
    }
}
