/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

import android.content.Context
import android.system.Os
import java.io.File
import java.io.IOException
import kotlin.math.ln
import kotlin.math.pow

/**
 * 二.2 三层记忆：会话层 / 应用层 / 长期层。
 *
 * ```
 * session  本次输入会话内刚用过的词     半衰 6 小时，切走应用或收起键盘即清空
 * package  当前应用包内的偏好           半衰 decayHalfLifeDays（默认 30 天）
 * longTerm 所有应用加起来的长期偏好     半衰 decayHalfLifeDays
 * ```
 *
 * 三层都按 `count * 0.5^(age / halfLife)` 衰减，再加权成 [boost]：
 *
 * ```
 * 0.25*ln(1+session) + 0.45*ln(1+package) + 0.20*ln(1+longTerm)   封顶 [MAX_BOOST]
 * ```
 *
 * **为什么分三层**：同一个词在微信和浏览器里的重要性是不一样的（“收到”“在吗”在微信高频），
 * 所以应用层必须按包名隔离；只按包隔离又会丢掉跨应用的通用偏好，所以再留一层长期偏好做兜底。
 *
 * **持久化**：`filesDir/user-ranking/personal.tsv`，与 `usage.tsv` 一样的四列 TSV
 * （`pkg \t word \t count \t lastUsedMs`）。会话层是易失的，不进文件。
 *
 * **写入时机**：修改只标脏，攒够 [WRITE_BATCH_SIZE] 条或调用 [flush]（切应用、退到后台、
 * 备份前）才整文件重写，和 [UserCandidateRanker] 的落盘策略一致，避免每次上屏都做一次 IO。
 *
 * 本类和任何排序引擎没有耦合，接线位置见交付说明；`pkg` 由调用方传入当前输入法的包名，
 * 拿不到时用 [DEFAULT_PACKAGE]。
 */
class LearningMemory(
    private val storage: Storage? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    /** 应用层与长期层的半衰期（天）。30 天 = 一个月没用就掉回一半权重。 */
    val decayHalfLifeDays: Double = DEFAULT_HALF_LIFE_DAYS,
    /** 会话层的半衰期（小时）。 */
    val sessionHalfLifeHours: Double = DEFAULT_SESSION_HALF_LIFE_HOURS,
    private val maxRows: Int = MAX_ROWS,
) {

    /** 最小存储抽象，让单测不碰 Android。 */
    interface Storage {
        fun read(): String?
        fun write(content: String)
    }

    /** 默认 [Storage]：写到 [file]，先写临时文件再原子替换。 */
    class FileStorage(
        private val file: File,
        private val replace: (File, File) -> Unit = { source, destination -> Os.rename(source.path, destination.path) },
    ) : Storage {
        override fun read(): String? {
            if (!file.exists()) {
                var parent = file.parentFile
                while (parent != null && !parent.exists()) parent = parent.parentFile
                if (parent != null && (!parent.isDirectory || !parent.canRead() || !parent.canExecute())) {
                    throw IOException("Learning memory directory is inaccessible")
                }
                return null
            }
            if (!file.isFile) throw IOException("Learning memory path is not a file")
            return file.readText()
        }

        override fun write(content: String) {
            file.parentFile?.mkdirs()
            if (file.exists() && !file.isFile) throw IOException("Learning memory path is not a file")
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(content)
            try {
                // POSIX rename replaces an existing file atomically on Android (API 23+).
                replace(tmp, file)
            } catch (error: Exception) {
                // A failed replacement must not delete or truncate the previous good database.
                throw IOException("Could not replace learning memory file", error)
            }
        }
    }

    /** 一条持久化记录：某个应用包下的一个词。 */
    data class MemoryRow(
        val pkg: String,
        val word: String,
        val count: Double,
        val lastUsedMs: Long,
    )

    /** 三层各自的衰减后计数，加上最终分数。导出、调参和单测都靠它。 */
    data class Layers(
        val session: Double,
        val packageLayer: Double,
        val longTerm: Double,
        val total: Double,
    )

    private class Cell(var count: Double, var lastUsedMs: Long)

    private val lock = Any()
    private val saveLock = Any()

    /** pkg -> word -> cell，应用层与长期层的唯一数据源。 */
    private val buckets = LinkedHashMap<String, LinkedHashMap<String, Cell>>()

    /** 会话层，键是 `pkg\u0000word`，不落盘。 */
    private val session = HashMap<String, Cell>()

    /** 二.3：连续被划过的次数，攒够 [IGNORE_PASSES_BEFORE_COOLDOWN] 次扣一次权重。 */
    private val passStreaks = LinkedHashMap<String, Int>()

    @Volatile private var loaded = false
    private var dirty = false
    private var pendingWrites = 0
    private data class DeferredUpdate(val pkg: String, val word: String, val weight: Double, val timestamp: Long)
    private val beforeLoad = ArrayList<DeferredUpdate>()

    // ---------------------------------------------------------------- 记录

    /**
     * 记录一次正向使用（上屏、自动上屏、点选都算）。
     *
     * [ts] 是事件发生时间，默认取 [clock]；测试可以传入固定的过去时间构造衰减场景。
     */
    fun record(pkg: String, word: String, ts: Long = clock(), weight: Double = 1.0) {
        val normalizedPkg = cleanPackage(pkg) ?: return
        val normalizedWord = cleanWord(word) ?: return
        if (!weight.isFinite() || weight == 0.0) return
        ensureLoaded()
        synchronized(lock) {
            if (!loaded) beforeLoad.add(DeferredUpdate(normalizedPkg, normalizedWord, weight, ts))
            addLocked(normalizedPkg, normalizedWord, weight, ts)
            touchSessionLocked(normalizedPkg, normalizedWord, weight, ts)
            if (weight > 0.0) passStreaks.remove(key(normalizedPkg, normalizedWord))
            dirty = true
            pendingWrites++
        }
        maybePersist()
    }

    /**
     * 二.3：连续划过。攒够 [IGNORE_PASSES_BEFORE_COOLDOWN] 次扣 [PASSED_OVER_WEIGHT]，
     * 与 [UserCandidateRanker.noteIgnored] 的三振逻辑保持一致。
     */
    fun notePassedOver(pkg: String, word: String, ts: Long = clock()) {
        val normalizedPkg = cleanPackage(pkg) ?: return
        val normalizedWord = cleanWord(word) ?: return
        ensureLoaded()
        synchronized(lock) {
            val k = key(normalizedPkg, normalizedWord)
            val streak = (passStreaks[k] ?: 0) + 1
            if (streak >= IGNORE_PASSES_BEFORE_COOLDOWN) {
                passStreaks.remove(k)
                if (!loaded) beforeLoad.add(DeferredUpdate(normalizedPkg, normalizedWord, -PASSED_OVER_WEIGHT, ts))
                addLocked(normalizedPkg, normalizedWord, -PASSED_OVER_WEIGHT, ts)
                pendingWrites++
            } else {
                passStreaks[k] = streak
                if (passStreaks.size > MAX_ROWS) passStreaks.remove(passStreaks.keys.first())
                return
            }
            dirty = true
        }
        maybePersist()
    }

    /** 选中这个词，取消它的划过计数（和 [UserCandidateRanker.noteSelected] 对齐）。 */
    fun noteSelected(pkg: String, word: String) {
        val normalizedPkg = cleanPackage(pkg) ?: return
        val normalizedWord = cleanWord(word) ?: return
        synchronized(lock) { passStreaks.remove(key(normalizedPkg, normalizedWord)) }
    }

    /** 二.3 / 三.4：上屏后又删掉，比普通划过更明确的负样本。 */
    fun noteDeleted(pkg: String, word: String, ts: Long = clock()) {
        penalize(pkg, word, DELETE_AFTER_COMMIT_WEIGHT, ts)
    }

    /** 切走输入法 / 收起键盘：本次会话作废，已经记住的负样本保留。 */
    fun noteSwitched(pkg: String, word: String? = null, ts: Long = clock()) {
        if (word != null) penalize(pkg, word, SWITCHED_WEIGHT, ts)
        clearSession()
    }

    /** 直接按权重扣减（负数），扣到 <= 0 就删行。 */
    fun penalize(pkg: String, word: String, amount: Double = 1.0, ts: Long = clock()) {
        if (amount <= 0.0) return
        record(pkg, word, ts, -amount)
    }

    /** 清空会话层（切应用、收起键盘、切走输入法时调用）。 */
    fun clearSession() {
        synchronized(lock) {
            if (session.isEmpty()) return
            session.clear()
        }
    }

    // ---------------------------------------------------------------- 查询

    /** 三层衰减后的计数与最终分数。 */
    fun layers(pkg: String, word: String, now: Long = clock()): Layers {
        val normalizedPkg = cleanPackage(pkg)
        val normalizedWord = cleanWord(word)
        if (normalizedPkg == null || normalizedWord == null) return Layers(0.0, 0.0, 0.0, 0.0)
        ensureLoaded()
        synchronized(lock) {
            val sessionCell = session[key(normalizedPkg, normalizedWord)]
            val sessionValue = decayed(
                sessionCell?.count ?: 0.0,
                sessionCell?.lastUsedMs ?: 0L,
                now,
                sessionHalfLifeHours / HOURS_PER_DAY,
            )
            val packageCell = buckets[normalizedPkg]?.get(normalizedWord)
            val packageValue = decayed(
                packageCell?.count ?: 0.0,
                packageCell?.lastUsedMs ?: 0L,
                now,
                decayHalfLifeDays,
            )
            var longTerm = 0.0
            for (cells in buckets.values) {
                val cell = cells[normalizedWord] ?: continue
                longTerm += decayed(cell.count, cell.lastUsedMs, now, decayHalfLifeDays)
            }
            val total = SESSION_WEIGHT * soft(sessionValue) +
                PACKAGE_WEIGHT * soft(packageValue) +
                LONG_TERM_WEIGHT * soft(longTerm)
            return Layers(sessionValue, packageValue, longTerm, total.coerceIn(0.0, MAX_BOOST))
        }
    }

    /**
     * 某个词在当前应用下的加成，恒在 `0.0..`[MAX_BOOST]。
     *
     * 接线时直接加到候选的排序分上；同词在不同 `pkg` 下分数不同，30 天不用会掉到接近 0。
     */
    fun boost(pkg: String, word: String, now: Long = clock()): Double = layers(pkg, word, now).total

    /** 当前应用包内按衰减后权重排序的词，供候选来源（三.3）查询。 */
    fun topWords(pkg: String, limit: Int = 20, now: Long = clock()): List<String> {
        if (limit <= 0) return emptyList()
        val normalizedPkg = cleanPackage(pkg) ?: return emptyList()
        ensureLoaded()
        val scored = synchronized(lock) {
            val cells = buckets[normalizedPkg] ?: return@synchronized emptyList<Pair<String, Double>>()
            cells.map { (word, cell) ->
                word to decayed(cell.count, cell.lastUsedMs, now, decayHalfLifeDays)
            }
        }
        return scored.asSequence()
            .filter { it.second > 0.0 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
            .toList()
    }

    // ---------------------------------------------------------------- 导入导出

    /** 所有持久化行；[pkg] 非空时只返回该包。 */
    fun rows(pkg: String? = null): List<MemoryRow> {
        ensureLoaded()
        val normalizedPkg = pkg?.let(::cleanPackage)
        synchronized(lock) {
            val result = ArrayList<MemoryRow>()
            for ((bucketPkg, cells) in buckets) {
                if (normalizedPkg != null && bucketPkg != normalizedPkg) continue
                for ((word, cell) in cells) {
                    result += MemoryRow(bucketPkg, word, cell.count, cell.lastUsedMs)
                }
            }
            return result.sortedWith(compareByDescending<MemoryRow> { it.lastUsedMs }.thenBy { it.pkg }.thenBy { it.word })
        }
    }

    /** `pkg \t word \t count \t lastUsedMs`，与 `usage.tsv` 同一种风格。 */
    fun exportTsv(): String = serializeRows(rows())

    private fun serializeRows(all: List<MemoryRow>): String {
        if (all.isEmpty()) return ""
        return all.joinToString(separator = "\n", postfix = "\n") { row ->
            "${row.pkg}\t${row.word}\t${row.count}\t${row.lastUsedMs}"
        }
    }

    /**
     * 三层分别的计数，导出/排查用。列：
     * `pkg \t word \t session \t package \t longTerm \t total \t lastUsedMs`。
     */
    fun layersTsv(now: Long = clock()): String {
        val all = rows()
        if (all.isEmpty()) return ""
        val builder = StringBuilder()
        for (row in all) {
            val layers = layers(row.pkg, row.word, now)
            builder.append(row.pkg).append('\t')
                .append(row.word).append('\t')
                .append(layers.session).append('\t')
                .append(layers.packageLayer).append('\t')
                .append(layers.longTerm).append('\t')
                .append(layers.total).append('\t')
                .append(row.lastUsedMs).append('\n')
        }
        return builder.toString()
    }

    /**
     * 合并若干行：同一个 (pkg, word) 求和并封顶 [MAX_COUNT]，时间取较新的那个。
     *
     * 语义与 `LearningRecords.mergeSummed` 一致，所以从备份里恢复也可以用这个方法。
     */
    fun mergeRows(incoming: List<MemoryRow>): Int {
        if (incoming.isEmpty()) return 0
        ensureLoaded()
        var changed = 0
        synchronized(lock) {
            for (row in incoming) {
                val normalizedPkg = cleanPackage(row.pkg) ?: continue
                val normalizedWord = cleanWord(row.word) ?: continue
                if (!row.count.isFinite() || row.count <= 0.0) continue
                if (!loaded) beforeLoad.add(DeferredUpdate(normalizedPkg, normalizedWord, row.count, row.lastUsedMs))
                addLocked(normalizedPkg, normalizedWord, row.count, row.lastUsedMs)
                changed++
                dirty = true
                pendingWrites++
            }
            trimLocked()
        }
        maybePersist()
        return changed
    }

    /** 解析并合并 [exportTsv] 的输出；坏行跳过（和 `usage.tsv` 的容错策略一致）。 */
    fun mergeTsv(tsv: String): Int {
        val parsed = ArrayList<MemoryRow>()
        for (line in tsv.lineSequence()) {
            val row = parse(line) ?: continue
            parsed += row
        }
        return mergeRows(parsed)
    }

    /**
     * 转成 `LearningRecords` / `UserCandidateRanker` 认识的条目列表。
     *
     * [codeOf] 让调用方把词映射回输入码（拼音码表在引擎层，`data/ranking` 不该自己维护一
     * 份）；不给就退化成用词本身当 code，仍然能被 `LearningRecords.mergeSummed` 合并。
     */
    fun exportEntries(
        pkg: String = DEFAULT_PACKAGE,
        codeOf: (String) -> String = { it },
    ): List<UserCandidateRanker.Entry> = rows(pkg).map { row ->
        UserCandidateRanker.Entry(
            code = codeOf(row.word),
            word = row.word,
            count = row.count,
            lastUsedMs = row.lastUsedMs,
        )
    }

    /** 从 `usage.tsv` 的条目合并进某个包；返回合并成功的条数。 */
    fun mergeEntries(entries: List<UserCandidateRanker.Entry>, pkg: String = DEFAULT_PACKAGE): Int =
        mergeRows(
            entries.mapNotNull { entry ->
                val word = cleanWord(entry.word) ?: return@mapNotNull null
                if (!entry.count.isFinite() || entry.count <= 0.0) return@mapNotNull null
                MemoryRow(pkg, word, entry.count, entry.lastUsedMs)
            }
        )

    // ---------------------------------------------------------------- 持久化

    /** 立刻落盘（脏了才写）。切应用、退后台、备份前调用。 */
    fun flush() = persist(force = true)

    private fun maybePersist() {
        if (synchronized(lock) { !loaded || pendingWrites < WRITE_BATCH_SIZE }) return
        persist(force = false)
    }

    private fun persist(force: Boolean) {
        val target = storage ?: return
        synchronized(saveLock) {
            // Retry loading before writing so a temporary read error cannot replace old data.
            ensureLoaded()
            val payload = synchronized(lock) {
                if (!loaded || !dirty || (!force && pendingWrites < WRITE_BATCH_SIZE)) return
                serializeLocked().also { dirty = false; pendingWrites = 0 }
            }
            try {
                target.write(payload)
            } catch (_: Exception) {
                synchronized(lock) { dirty = true; pendingWrites = pendingWrites.coerceAtLeast(1) }
            }
        }
    }

    private fun serializeLocked(): String = serializeRows(rows())

    private fun parse(line: String): MemoryRow? {
        val trimmed = line.trimEnd('\r')
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split('\t')
        if (parts.size != 4) return null
        val pkg = cleanPackage(parts[0]) ?: return null
        val word = cleanWord(parts[1]) ?: return null
        val count = parts[2].toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: return null
        val lastUsed = parts[3].toLongOrNull()?.takeIf { it >= 0L } ?: return null
        return MemoryRow(pkg, word, count, lastUsed)
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val raw = try { storage?.read() } catch (_: Exception) { return }
            // Pending edits were visible in memory while the read was unavailable. Rebuild from
            // the recovered file and replay those edits in order, including negative feedback.
            buckets.clear()
            for (line in raw.orEmpty().lineSequence()) {
                val row = parse(line) ?: continue
                val cells = buckets.getOrPut(row.pkg) { LinkedHashMap() }
                val existing = cells[row.word]
                if (existing == null) {
                    cells[row.word] = Cell(row.count.coerceAtMost(MAX_COUNT), row.lastUsedMs)
                } else {
                    existing.count = (existing.count + row.count).coerceAtMost(MAX_COUNT)
                    if (row.lastUsedMs > existing.lastUsedMs) existing.lastUsedMs = row.lastUsedMs
                }
            }
            beforeLoad.forEach { addLocked(it.pkg, it.word, it.weight, it.timestamp) }
            beforeLoad.clear()
            trimLocked()
            loaded = true
        }
    }

    /** Wait for any concurrent load as well as starting it; call on a worker thread. */
    internal fun preloadBlocking() {
        synchronized(lock) { ensureLoaded() }
    }

    private fun trimLocked() {
        val total = buckets.values.sumOf { it.size }
        if (total <= maxRows) return
        val all = ArrayList<Pair<String, String>>(total)
        for ((pkg, cells) in buckets) for (word in cells.keys) all += pkg to word
        all.sortedBy { buckets[it.first]?.get(it.second)?.lastUsedMs ?: 0L }
            .take(total - maxRows)
            .forEach { (pkg, word) ->
                buckets[pkg]?.remove(word)
                if (buckets[pkg]?.isEmpty() == true) buckets.remove(pkg)
            }
    }

    private fun addLocked(pkg: String, word: String, weight: Double, ts: Long) {
        val cells = buckets.getOrPut(pkg) { LinkedHashMap() }
        val existing = cells[word]
        if (existing == null) {
            if (weight > 0.0) cells[word] = Cell(weight.coerceAtMost(MAX_COUNT), ts)
            return
        }
        val previous = if (ts - existing.lastUsedMs < MILLIS_PER_DAY) existing.count
            else decayed(existing.count, existing.lastUsedMs, ts, decayHalfLifeDays)
        val next = (previous + weight).coerceAtMost(MAX_COUNT)
        if (next <= 0.0) {
            cells.remove(word)
            if (cells.isEmpty()) buckets.remove(pkg)
        } else {
            existing.count = next
            if (ts > existing.lastUsedMs) existing.lastUsedMs = ts
        }
    }

    private fun touchSessionLocked(pkg: String, word: String, weight: Double, ts: Long) {
        val k = key(pkg, word)
        val cell = session[k]
        if (cell == null) {
            if (weight > 0.0) session[k] = Cell(weight.coerceAtMost(MAX_COUNT), ts)
            return
        }
        val previous = if (ts - cell.lastUsedMs < MILLIS_PER_DAY / 24) cell.count
            else decayed(cell.count, cell.lastUsedMs, ts, sessionHalfLifeHours / HOURS_PER_DAY)
        val next = (previous + weight).coerceAtMost(MAX_COUNT)
        if (next <= 0.0) session.remove(k) else {
            cell.count = next
            if (ts > cell.lastUsedMs) cell.lastUsedMs = ts
        }
    }

    private fun decayed(count: Double, lastUsedMs: Long, now: Long, halfLifeDays: Double): Double {
        if (count <= 0.0 || !count.isFinite()) return 0.0
        if (halfLifeDays <= 0.0 || lastUsedMs <= 0L) return count
        val ageDays = (now - lastUsedMs).coerceAtLeast(0L) / MILLIS_PER_DAY.toDouble()
        return count * 0.5.pow(ageDays / halfLifeDays)
    }

    private fun soft(value: Double): Double = if (value <= 0.0) 0.0 else ln(1.0 + value)

    private fun key(pkg: String, word: String): String = "$pkg\u0000$word"

    private fun cleanPackage(pkg: String): String? {
        val cleaned = pkg.trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.any { it == '\t' || it == '\n' || it == '\r' || it == '\u0000' }) return null
        return cleaned
    }

    private fun cleanWord(word: String): String? {
        val cleaned = word.trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.any { it == '\t' || it == '\n' || it == '\r' || it == '\u0000' }) return null
        return cleaned
    }

    companion object {
        /** 拿不到当前应用包名时用的桶名。 */
        const val DEFAULT_PACKAGE = "default"

        const val DEFAULT_HALF_LIFE_DAYS = 30.0
        const val DEFAULT_SESSION_HALF_LIFE_HOURS = 6.0

        const val SESSION_WEIGHT = 0.25
        const val PACKAGE_WEIGHT = 0.45
        const val LONG_TERM_WEIGHT = 0.20
        const val MAX_BOOST = 1.5

        /** 单行计数的封顶，和 `LearningRecords.MAX_COUNT` 一致。 */
        const val MAX_COUNT = 1000.0

        const val MAX_ROWS = 8000
        const val WRITE_BATCH_SIZE = 20

        /** 二.3：连续划过多少次扣一次权重。 */
        const val IGNORE_PASSES_BEFORE_COOLDOWN = 3

        /** 一次扣减的权重：3 次划过约等于掉一半。 */
        const val PASSED_OVER_WEIGHT = 0.5

        /** 上屏后删除：一次扣 1.5，大于一次选中的 +1.0，所以净效果是降权。 */
        const val DELETE_AFTER_COMMIT_WEIGHT = 1.5

        /** 切走输入法/键盘：一次扣 1.0。 */
        const val SWITCHED_WEIGHT = 1.0

        private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L
        private const val HOURS_PER_DAY = 24.0

        /** `filesDir/user-ranking/personal.tsv`。 */
        fun fileFor(context: Context): File =
            File(File(context.filesDir, "user-ranking"), "personal.tsv")

        @Volatile
        private var shared: LearningMemory? = null

        /** 进程内共享实例（懒加载，首次 [boost]/[record] 才读文件）。 */
        fun get(context: Context): LearningMemory =
            shared ?: synchronized(this) {
                shared ?: LearningMemory(FileStorage(fileFor(context))).also { shared = it }
            }
    }
}
