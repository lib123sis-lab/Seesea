// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lm

import android.content.Context
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Process-wide adaptive cache for the word-level LM, with a small on-disk mirror so the
 * user's own word pairs survive a restart instead of resetting every session.
 *
 * The candidate strip and the sentence decoder share one [CacheLm] so a word the user just
 * committed nudges both paths; keeping it here avoids threading a second singleton through the
 * component tree. It only ever holds word/pair counters, never the text the user typed; the file
 * lives in app-private storage and is written off the input thread.
 */
internal object LmCache {

    val cache: CacheLm = CacheLm()

    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "lm-cache-persist").apply { isDaemon = true }
    }
    private val pending = AtomicInteger(0)

    @Volatile
    private var file: File? = null

    /** Loads the persisted counters (call once from warmup, off the main thread). */
    fun install(context: Context) {
        if (file != null) return
        runCatching {
            val dir = File(context.filesDir, "lm").apply { mkdirs() }
            val target = File(dir, "cache-lm.tsv")
            file = target
            if (target.isFile && target.length() > 0) {
                val lines = target.bufferedReader().useLines { it.toList() }
                cache.restore(lines)
                Timber.i("lm cache restored %d lines", lines.size)
            }
        }.onFailure { Timber.w(it, "lm cache install failed") }
    }

    /** Records a single committed segment when it is a short Chinese word. */
    fun noteCommitted(text: String) {
        val word = text.trim()
        if (word.isEmpty() || word.length > MAX_WORD_LENGTH) return
        if (word.any { !it.isCjk() }) return
        cache.noteCommitted(listOf(word))
        schedulePersist()
    }

    /**
     * Writes at most once per [PERSIST_EVERY_COMMITS] commits (plus a final flush when the
     * process dies is not attempted; the file is a cache, not the source of truth). The counters
     * are tiny, so a full rewrite is cheaper than append bookkeeping.
     */
    private fun schedulePersist() {
        val target = file ?: return
        if (pending.incrementAndGet() < PERSIST_EVERY_COMMITS) return
        pending.set(0)
        io.execute {
            runCatching {
                val lines = cache.snapshot()
                val temp = File(target.parentFile, target.name + ".tmp")
                temp.bufferedWriter().use { writer ->
                    for (line in lines) {
                        writer.append(line)
                        writer.append('\n')
                    }
                }
                if (!temp.renameTo(target)) {
                    target.delete()
                    temp.renameTo(target)
                }
            }.onFailure { Timber.w(it, "lm cache persist failed") }
        }
    }

    /** Forces a synchronous write; used by tests and by the settings clear action. */
    fun flushNow() {
        val target = file ?: return
        pending.set(0)
        io.execute {
            runCatching {
                target.bufferedWriter().use { writer ->
                    for (line in cache.snapshot()) {
                        writer.append(line)
                        writer.append('\n')
                    }
                }
            }.onFailure { Timber.w(it, "lm cache flush failed") }
        }
    }

    /** Clears both the in-memory counters and the file. */
    fun clear(context: Context) {
        cache.clear()
        val target = file ?: File(File(context.filesDir, "lm"), "cache-lm.tsv").also { file = it }
        io.execute { runCatching { target.delete() }.onFailure { Timber.w(it, "lm cache delete failed") } }
    }

    private fun Char.isCjk(): Boolean =
        this in '\u4E00'..'\u9FFF' || this in '\u3400'..'\u4DBF'

    private const val MAX_WORD_LENGTH = 8
    private const val PERSIST_EVERY_COMMITS = 8
}
