/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.core

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Small in-memory diagnostic ring used by bug reports.
 *
 * The bus is deliberately allocation-light and never writes to disk on [record]. The last
 * [CAPACITY] events stay in a fixed array; [dump] and [snapshot] copy them out in chronological
 * order, and [dumpCrash] flushes the ring to app-private storage from an uncaught-exception
 * handler. Messages are single-line and capped so a full ring plus the crash header stays below
 * [MAX_CRASH_DUMP_BYTES].
 */
object DebugBus {

    const val CAPACITY = 512
    const val MAX_CRASH_DUMP_BYTES = 256 * 1024
    const val RETAINED_CRASH_DUMPS = 5

    private const val MAX_ENTRY_CHARS = 384
    private const val DIR_NAME = "diagnostics"
    private const val CRASH_PREFIX = "crash-"

    enum class Level { VERBOSE, DEBUG, INFO, WARN, ERROR }

    data class Entry(
        val timestamp: Long,
        val level: Level,
        val tag: String,
        val message: String,
    )

    private val lock = Any()
    private val ring = arrayOfNulls<Entry>(CAPACITY)
    private var start = 0
    private var count = 0
    private val total = AtomicLong()

    /** Appends one event. Oldest entries are overwritten once the ring is full. */
    fun record(level: Level, tag: String, message: String) {
        val entry = Entry(
            timestamp = System.currentTimeMillis(),
            level = level,
            tag = tag.replace('\n', ' ').replace('\r', ' ').take(48).ifBlank { "bus" },
            message = message.replace('\n', ' ').replace('\r', ' ').take(MAX_ENTRY_CHARS),
        )
        synchronized(lock) {
            if (count < CAPACITY) {
                ring[(start + count) % CAPACITY] = entry
                count++
            } else {
                ring[start] = entry
                start = (start + 1) % CAPACITY
            }
        }
        total.incrementAndGet()
    }

    fun record(tag: String, message: String) = record(Level.INFO, tag, message)

    fun size(): Int = synchronized(lock) { count }

    /** Number of events dropped because the ring was full. */
    fun dropped(): Long = (total.get() - size()).coerceAtLeast(0L)

    fun clear() {
        synchronized(lock) {
            ring.fill(null)
            start = 0
            count = 0
        }
        total.set(0L)
    }

    /** Returns up to [limit] newest entries in chronological order. */
    fun snapshot(limit: Int = CAPACITY): List<Entry> = synchronized(lock) {
        val n = limit.coerceIn(0, count)
        val from = start + (count - n)
        ArrayList<Entry>(n).apply {
            for (i in 0 until n) {
                add(ring[(from + i) % CAPACITY]!!)
            }
        }
    }

    fun dump(): String = buildString {
        for (entry in snapshot()) {
            append(format(entry)).append('\n')
        }
    }

    /** Three lines appended to the settings diagnostics export. */
    fun summaryLines(): List<String> {
        val entries = snapshot()
        val last = entries.lastOrNull()
        val errors = entries.count { it.level == Level.ERROR }
        return listOf(
            "debugBus: entries=${entries.size}/$CAPACITY dropped=${dropped()}",
            "debugBus.last: " + (last?.let { "[${it.level}] ${it.tag}: ${it.message.take(80)}" } ?: "empty"),
            "debugBus.errors: $errors",
        )
    }

    /** Called from the uncaught-exception handler; never throws. */
    fun dumpCrash(context: Context, thread: Thread, error: Throwable): File? =
        runCatching {
            writeCrashDump(File(context.filesDir, DIR_NAME), thread, error)
        }.getOrNull()

    internal fun writeCrashDump(
        directory: File,
        thread: Thread,
        error: Throwable,
        now: Long = System.currentTimeMillis(),
    ): File? {
        if (!directory.isDirectory && !directory.mkdirs()) return null
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date(now))
        val file = uniqueFile(directory, "$CRASH_PREFIX$stamp.txt")
        val header = buildString {
            appendLine("Penguin IME diagnostic crash dump")
            appendLine("time=${SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date(now))}")
            appendLine("thread=${thread.name}")
            appendLine("exception=${error.javaClass.name}: ${error.message.orEmpty()}")
            appendLine("--- stack ---")
            val stack = error.stackTraceToString()
            appendLine(if (stack.length > 64 * 1024) stack.take(64 * 1024) + "<truncated>" else stack)
            appendLine("--- debug bus (last ${size()}) ---")
        }
        val text = truncateUtf8(header + dump(), MAX_CRASH_DUMP_BYTES)
        return runCatching {
            file.writeText(text, Charsets.UTF_8)
            prune(directory)
            file
        }.getOrNull()
    }

    private fun format(entry: Entry): String {
        val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(entry.timestamp))
        return "$time ${entry.level.name.take(1)} ${entry.tag}: ${entry.message}"
    }

    private fun uniqueFile(directory: File, name: String): File {
        var file = File(directory, name)
        var suffix = 1
        val stem = name.removeSuffix(".txt")
        while (file.exists()) {
            file = File(directory, "$stem-$suffix.txt")
            suffix++
        }
        return file
    }

    private fun prune(directory: File) {
        val files = directory.listFiles { file ->
            file.isFile && file.name.startsWith(CRASH_PREFIX) && file.name.endsWith(".txt")
        } ?: return
        files.sortedByDescending { it.name }.drop(RETAINED_CRASH_DUMPS).forEach { stale ->
            runCatching { stale.delete() }
        }
    }

    /** UTF-8 safe truncation: cuts on a character boundary and appends one marker line. */
    private fun truncateUtf8(text: String, maxBytes: Int): String {
        if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text
        val marker = "\n<truncated>\n"
        val budget = (maxBytes - marker.toByteArray(Charsets.UTF_8).size).coerceAtLeast(0)
        var low = 0
        var high = text.length
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (text.substring(0, mid).toByteArray(Charsets.UTF_8).size <= budget) {
                low = mid
            } else {
                high = mid - 1
            }
        }
        return text.substring(0, low) + marker
    }
}
