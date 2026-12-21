/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Looper
import android.os.StrictMode
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * I 段性能整改：九键路径的轻量埋点与主线程检测。
 *
 * 这里刻意不依赖任何第三方埋点框架：
 * - [strictModeProbe] 只在 debuggable 构建里临时挂上 StrictMode 的 disk/network 检测，块结束
 *   后恢复原线程策略，用来发现"词库 IO 又跑回主线程"这类回归（251）。
 * - [noteMainThreadWork] 在真正的主线程热点被调用时记一条（每个标签只警告一次），配合
 *   prewarm 采样，能在用户反馈日志里看出主线程是否做过扫描
 *   （251/255）。
 * - [beginInput]/[markCandidates]/[markCommit] 是"输入→候选→上屏"三段耗时的公开接口（270）。
 *   键盘侧还没接线时调用是 no-op（beginInput 之外不会产生数据），接线后立即有分位数据。
 * - [record]/[timed] 是内部计数器，报告里引用的估算/实测数字都来自这里。
 *
 * 所有方法都允许任意线程调用；所有 Android 调用都包在 runCatching 里，因此纯 JVM 单测
 * （android.jar stub 会抛 "not mocked"）不会因为埋点而失败。
 */
internal object NineKeyPerf {

    private const val TAG = "NineKeyPerf"

    /** 252: 单次按键到候选展示的目标上限，超过时 debug 日志提示。 */
    const val CANDIDATE_BUDGET_MS = 30L

    /** 253: 首键可用（index 分片发布）的目标。 */
    const val FIRST_KEY_BUDGET_MS = 150L

    /** 真机诊断日志的节流：每 32 次候选发布打一轮分位（约十几秒正常输入）。 */
    private const val PERF_LOG_EVERY = 32

    @Volatile
    private var attached = false

    @Volatile
    private var debuggable = false

    @Volatile
    private var lowMemoryDevice = false

    private val stats = ConcurrentHashMap<String, MutableStats>()

    /**
     * 卡顿整改：微秒级计数。`publishLocalCandidates` 里的分段（分段/取词/侧栏/合成）通常在
     * 1ms 以下，[record] 的毫秒粒度看不出谁贵，只能用微秒。
     */
    private val microStats = ConcurrentHashMap<String, MutableStats>()

    /** 每个"主线程热点"标签只警告一次，避免刷日志/拖慢输入。 */
    private val mainThreadReports = ConcurrentHashMap<String, AtomicInteger>()

    private val inputStartedAt = ThreadLocal<Long?>()
    private val candidatesMarked = ThreadLocal<Boolean>()

    /** [notePublish] 的计数：每 [PERF_LOG_EVERY] 次发布打一轮分位小结。 */
    private val publishCount = AtomicInteger()

    private class MutableStats(bucketCount: Int = MicroHistogram.BUCKET_COUNT) {
        var samples: Int = 0

        /** [record] 路径累加毫秒。 */
        var totalMs: Long = 0L

        /** [recordMicros] 路径累加微秒；两者分开存，避免「微秒被当成毫秒」的均值错标。 */
        var totalMicros: Long = 0L

        /** [record] 路径的最慢毫秒。 */
        var maxMs: Long = 0L

        /** [recordMicros] 路径的最慢微秒，与 [maxMs] 分开存，避免又混单位。 */
        var maxMicros: Long = 0L
        val histogram = MicroHistogram(bucketCount)
    }

    /** 一次性读取构建/设备属性；由 [NineKeyLexicon] 的加载线程调用。 */
    fun attach(context: Context) {
        if (attached) return
        synchronized(this) {
            if (attached) return
            val info = runCatching { context.applicationInfo }.getOrNull()
            debuggable = info != null &&
                (info.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            lowMemoryDevice = runCatching {
                val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                manager.isLowRamDevice
            }.getOrDefault(false)
            attached = true
        }
    }

    val isLowMemoryDevice: Boolean get() = lowMemoryDevice

    val isDebuggable: Boolean get() = debuggable

    fun isMainThread(): Boolean =
        runCatching { Looper.myLooper() == Looper.getMainLooper() }.getOrDefault(false)

    /**
     * 251：在一个可能做词库 IO 的块上临时开启 StrictMode 检测。
     *
     * 只在 debuggable 构建里生效；检测策略是块内临时替换、finally 恢复，所以不会改变
     * 应用其他位置的 StrictMode 行为，也不会在 release 构建里留下开销。
     */
    fun <T> strictModeProbe(label: String, block: () -> T): T {
        if (!debuggable) return block()
        val previous = runCatching { StrictMode.getThreadPolicy() }.getOrNull()
            ?: return block()
        return try {
            runCatching {
                StrictMode.setThreadPolicy(
                    StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build()
                )
            }
            Timber.v("nine-key strict-mode probe: %s", label)
            block()
        } finally {
            runCatching { StrictMode.setThreadPolicy(previous) }
        }
    }

    /**
     * 251/255：在可能跑在主线程的 CPU/IO 热点上调用；只在主线程时记录，且同一标签只警告
     * 一次。返回 true 表示本次确实在主线程（调用方可据此降级）。
     */
    fun noteMainThreadWork(label: String): Boolean {
        if (!isMainThread()) return false
        val count = mainThreadReports.getOrPut(label) { AtomicInteger(0) }.incrementAndGet()
        if (count == 1 || count % 128 == 0) {
            Timber.w("nine-key work on main thread: %s (%d times)", label, count)
        }
        return true
    }

    /** 便捷入口：词库/表的扫描类调用。 */
    fun noteMainThreadScan(label: String): Boolean = noteMainThreadWork("scan.$label")

    /** 270：一次输入开始（键盘 onSubmit/按键分发处接线）。 */
    fun beginInput() {
        inputStartedAt.set(System.nanoTime())
        candidatesMarked.set(false)
    }

    /** 270：候选发布完成（候选条 render 前调用）。 */
    fun markCandidates() {
        val start = inputStartedAt.get() ?: return
        if (candidatesMarked.get() == true) return
        candidatesMarked.set(true)
        val elapsedMs = elapsedMs(start)
        record("inputToCandidates", elapsedMs)
        if (elapsedMs > CANDIDATE_BUDGET_MS) {
            Timber.w("nine-key input→candidates %dms (budget %dms)", elapsedMs, CANDIDATE_BUDGET_MS)
        }
    }

    /** 270：候选上屏完成（commitText 成功后调用）。 */
    fun markCommit() {
        val start = inputStartedAt.get() ?: return
        val elapsedMs = elapsedMs(start)
        record("inputToCommit", elapsedMs)
        if (elapsedMs > CANDIDATE_BUDGET_MS * 2) {
            Timber.w("nine-key input→commit %dms", elapsedMs)
        }
        inputStartedAt.remove()
        candidatesMarked.remove()
    }

    /** 内部计数器：一次长度已知的耗时。 */
    fun record(label: String, durationMs: Long) {
        if (label.isBlank() || durationMs < 0L) return
        val entry = stats.getOrPut(label) { MutableStats() }
        synchronized(entry) {
            entry.samples++
            entry.totalMs += durationMs
            if (durationMs > entry.maxMs) entry.maxMs = durationMs
        }
    }

    fun <T> timed(label: String, block: () -> T): T {
        val start = System.nanoTime()
        try {
            return block()
        } finally {
            record(label, elapsedMs(start))
        }
    }

    /** 卡顿整改：微秒计时版本，用于按键路径上的细粒度分段。 */
    fun <T> timedMicros(label: String, block: () -> T): T {
        val start = System.nanoTime()
        try {
            return block()
        } finally {
            recordMicros(label, (System.nanoTime() - start) / 1_000L)
        }
    }

    fun recordMicros(label: String, durationMicros: Long) {
        // 发布路径每帧要记 4–5 段（分段/取词/侧栏/合成），每段一次 map + 锁 + 计数。
        // release 构建里没人看这些数字，直接跳过；debug 构建保留以便真机定位。
        if (!debuggable) return
        if (label.isBlank() || durationMicros < 0L) return
        val entry = microStats.getOrPut(label) {
            // A burst can queue behind many native decodes. Preserve the 250 µs
            // resolution and the original range for existing UI budget checks.
            MutableStats(when (label) {
                "engine.queue" -> 8192
                "engine.native", "engine.job" -> 2048
                else -> MicroHistogram.BUCKET_COUNT
            })
        }
        synchronized(entry) {
            entry.samples++
            entry.totalMicros += durationMicros
            if (durationMicros > entry.maxMicros) entry.maxMicros = durationMicros
            entry.histogram.add(durationMicros)
        }
    }

    /** 微秒计数的快照；字段含义与 [Stats] 相同，单位是微秒。 */
    fun microsSnapshot(): Map<String, Stats> {
        val copy = LinkedHashMap<String, Stats>(microStats.size)
        for ((label, entry) in microStats) {
            synchronized(entry) {
                copy[label] = Stats(
                    samples = entry.samples,
                    totalMs = entry.totalMicros / 1000L,
                    maxMs = entry.maxMicros / 1000L,
                    p95Micros = entry.histogram.p95Micros(),
                    overflows = entry.histogram.overflows,
                    totalMicros = entry.totalMicros,
                    maxMicros = entry.maxMicros
                )
            }
        }
        return copy
    }

    /**
     * 真机验收用：把当前分位打成 logcat 行（tag 仍是 NineKeyPerf）。
     *
     * 总纲的「按键到候选首帧 P95≤16ms」原先没有任何可现场读取的口径——profiler 只能看一次，
     * 而这里把 P95 直接写进日志，`adb logcat -s NineKeyPerf` 就能收集一整轮输入的分位。
     */
    fun logSnapshot() {
        for ((label, entry) in snapshot()) {
            Timber.i(
                "nine-key perf %s: n=%d avg=%.2fms max=%dms",
                label, entry.samples, entry.avgMs, entry.maxMs
            )
        }
        for ((label, entry) in microsSnapshot()) {
            Timber.i(
                "nine-key micros %s: n=%d avg=%.3fms p95=%.3fms max=%.3fms overflow=%d",
                label, entry.samples, entry.avgMs,
                entry.p95Micros / 1000.0, entry.maxMicros / 1000.0, entry.overflows
            )
        }
    }

    /**
     * 每次发布候选调一次；debug 构建里每 [PERF_LOG_EVERY] 次打一轮分位小结。
     *
     * 之所以不每次按键都打：一行日志在主线程上就是一次 IPC，输入期每条都刷会把测量本身变成
     * 噪声；32 次一轮（约十几秒正常输入）既够统计，也不至于污染热路径。
     */
    fun notePublish() {
        if (!debuggable) return
        if (publishCount.incrementAndGet() % PERF_LOG_EVERY != 0) return
        logSnapshot()
    }

    /** 诊断/测试快照；返回副本，调用方可以安全遍历。 */
    fun snapshot(): Map<String, Stats> {
        val copy = LinkedHashMap<String, Stats>(stats.size)
        for ((label, entry) in stats) {
            synchronized(entry) {
                copy[label] = Stats(entry.samples, entry.totalMs, entry.maxMs)
            }
        }
        return copy
    }

    /** 单测隔离用。 */
    fun resetForTests() {
        stats.clear()
        microStats.clear()
        mainThreadReports.clear()
        inputStartedAt.remove()
        candidatesMarked.remove()
    }

    /**
     * 仅测试：JVM 单测没有 ApplicationInfo，[debuggable] 恒为 false，于是 [recordMicros]
     * 直接 no-op，微秒统计的累加与均值无从验证。真实构建里该标志只由 [attach] 写入。
     */
    internal fun markDebuggableForTests(enabled: Boolean) {
        debuggable = enabled
    }

    private fun elapsedMs(startNs: Long): Long =
        ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)

    data class Stats(
        val samples: Int,
        val totalMs: Long,
        val maxMs: Long,
        /**
         * 第 95 百分位的上界（微秒），来自 [MicroHistogram] 的 0.25ms 分档直方图。
         *
         * 上界而非精确值：真实耗时落在 [p95Micros - 250, p95Micros] 之间。对「P95≤16ms」
         * 这种门禁，上界判定更严格，不会把 16.2ms 的样本报成通过。
         */
        val p95Micros: Long = 0L,
        /** 超出各标签直方图量程（默认 64ms）的样本数；这些样本必然是超预算的，单独计数。 */
        val overflows: Long = 0L,
        /**
         * [recordMicros] 路径的累计微秒。存在理由：微秒样本曾被累加进 [totalMs]，
         * 于是 `avgMs` 被打印成 `avg=14006.846ms p95=22.000ms` 这种「均值大于最大值」的
         * 错标数字（真机 2026-12-03 实测）。两个单位分开存，平均值才有意义。
         */
        val totalMicros: Long = 0L,
        /**
         * [recordMicros] 路径的真实最大值（微秒）。日志用毫秒小数打印：整数毫秒会把
         * 750µs 截成 `max=0.000ms`，仍然显得 p95 大于 max。
         */
        val maxMicros: Long = 0L
    ) {
        val avgMs: Double
            get() = when {
                samples == 0 -> 0.0
                totalMicros > 0L -> totalMicros.toDouble() / 1000.0 / samples
                else -> totalMs.toDouble() / samples
            }
    }
}

/**
 * 微秒直方图：0.25ms 一档、默认 0–64ms 共 [BUCKET_COUNT] 档，更慢的样本落到 [overflows]。
 *
 * 存在的理由：总纲要求「按键到候选首帧 P95≤16ms」，而只记计数/总和/最大值的统计算不出分位。
 * 保样本列表再排序会给按键热路径加一次分配和一次排序，所以用定长计数桶：一次自增即可，
 * 默认每个标签使用 2KB 的 LongArray，且只在 debuggable 构建里累加。
 *
 * 纯 Kotlin、无 Android 依赖，可以直接在 JVM 单测里验证分位语义。
 */
internal class MicroHistogram(bucketCount: Int = BUCKET_COUNT) {

    private val buckets = LongArray(bucketCount)
    private var total = 0L

    /** 真实样本的最大值（微秒）；分位读数用它收敛，避免报出超过实测最大值的档位上界。 */
    private var maxMicros = 0L

    var overflows: Long = 0L
        private set

    fun add(durationMicros: Long) {
        if (durationMicros < 0L) return
        total++
        if (durationMicros > maxMicros) maxMicros = durationMicros
        val bucket = durationMicros / BUCKET_MICROS
        if (bucket >= buckets.size) overflows++ else buckets[bucket.toInt()]++
    }

    /**
     * 第 95 百分位的读数；无样本返回 0。
     *
     * 分位位置用最近秩（nearest-rank）：0 基下标 = `ceil(0.95 * total) - 1`，并夹在
     * `[0, total - 1]` 内（见 [percentileIndex]）。直方图只存档位计数、不知道档内真实值，
     * 所以取所在档的上界；再与 [maxMicros] 取小，保证读数不会超过本轮实测最大值。
     *
     * 旧实现直接返回档位上界：1500µs 的样本会被报成 1750µs，日志里因此出现
     * `p95=2.750ms max=2.000ms` 这类 p95 > max 的取整错误。
     */
    fun p95Micros(): Long {
        if (total <= 0L) return 0L
        val index = percentileIndex(total)
        var seen = 0L
        for (bucket in buckets.indices) {
            seen += buckets[bucket]
            if (seen > index) {
                return minOf((bucket + 1) * BUCKET_MICROS, maxMicros)
            }
        }
        // 第 95 百分位落在超量程样本里：量程上界已经表示「必然超预算」，保持保守读数。
        return minOf(buckets.size * BUCKET_MICROS, maxMicros)
    }

    companion object {
        /** 每一档代表的微秒宽度；0.25ms 足以把 16ms 与 16.2ms 分开。 */
        const val BUCKET_MICROS = 250L

        /** 档数：256 × 0.25ms = 64ms，覆盖到「明显卡顿」还够用。 */
        const val BUCKET_COUNT = 256

        /**
         * 最近秩分位的 0 基下标：`ceil(percent / 100 * count) - 1`，上限 `count - 1`。
         *
         * `count == 0` 时返回 0（调用方需先判空）；1 个样本时下标为 0，不会被 ceil 成 0
         * 之后又减 1 而越界。
         */
        internal fun percentileIndex(count: Long, percent: Long = 95L): Long {
            if (count <= 0L) return 0L
            val rank = (count * percent + 99L) / 100L
            return (rank - 1L).coerceIn(0L, count - 1L)
        }
    }
}

/**
 * P 段：发布路径上的「同键复用」小 LRU 缓存。
 *
 * 一次按键往往触发两次以上的 `publishLocalCandidates()`（下一词预测就绪、整句 DP 就绪、
 * 分词计划就绪都会重新发布），而这些重发的输入串完全相同。分段 DP 与八表取词是发布里最贵的
 * 两段，重复跑纯属浪费，所以按「缓存键」复用：键不同就重算，键相同直接返回上次结果。
 *
 * 279：默认容量仍是 1（等价于旧单槽语义，既有测试与调用方不受影响）；可以落到 2 以上的
 * 调用方（分段 DP、取词结果）用少量槽位覆盖「退格一位 → 再打回来」「左列回选」这类来回
 * 震荡的串，避免每次都把最贵的一段重跑一遍。
 *
 * 结果连 null 一起缓存 —— 否则「这一串确实没有分段计划」会每键重算一遍。键里需要包含所有
 * 会影响结果的输入（数字串、词库代数、音节表身份、开关、前文），由调用方拼接。
 *
 * 只在主线程使用（与 `publishLocalCandidates` 同线程），因此不加锁；纯 JVM 单测可直接验证
 * 命中/失效语义。
 */
internal class NineKeySlotMemo<V>(private val capacity: Int = DEFAULT_CAPACITY) {

    /** null 也是有效结果，所以不能直接用 Map 的 null 表示「未命中」。 */
    private class Slot<V>(val value: V?)

    private val entries =
        object : LinkedHashMap<String, Slot<V>>(capacity, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, Slot<V>>
            ): Boolean = size > capacity
        }

    private var hits = 0
    private var misses = 0

    /** 命中则返回上次结果（可能是 null），否则计算并记住。 */
    fun get(label: String, compute: () -> V?): V? {
        val slot = entries[label]
        if (slot != null) {
            hits++
            return slot.value
        }
        misses++
        val fresh = compute()
        entries[label] = Slot(fresh)
        return fresh
    }

    /** 只写槽：调用方自己决定「空结果不缓存」这类策略时用。 */
    fun put(label: String, value: V) {
        entries[label] = Slot(value)
    }

    /** 命中时返回值（值本身可能为 null）；未命中同样返回 null，需要时先用 [contains]。 */
    fun cachedValue(label: String): V? = entries[label]?.value

    fun contains(label: String): Boolean = entries.containsKey(label)

    fun invalidate() {
        entries.clear()
    }

    val hitCount: Int get() = hits

    val missCount: Int get() = misses

    val isCached: Boolean get() = entries.isNotEmpty()

    /** 单测隔离用。 */
    fun reset() {
        invalidate()
        hits = 0
        misses = 0
    }

    companion object {
        /** 旧单槽语义；只有明确需要震荡复用的调用方才会调大。 */
        const val DEFAULT_CAPACITY = 1
    }
}
