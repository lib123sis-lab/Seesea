// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

internal data class HyRecord(val source: String, val result: String, val pinned: Boolean = false)

internal object HyHistory {
    private val io = Executors.newSingleThreadExecutor()
    private val state = MutableStateFlow<List<HyRecord>>(emptyList())
    val items = state.asStateFlow()

    private const val LIMIT = 20
    @Volatile private var generation = 0L
    internal fun revision() = generation

    /** A continuing draft may replace its own recent entry, never a pinned item. */
    internal fun merge(rows: List<HyRecord>, entry: HyRecord, previous: HyRecord?): List<HyRecord> {
        val wasPinned = rows.any { it.pinned && it.source == entry.source && it.result == entry.result }
        val newest = entry.copy(pinned = wasPinned || entry.pinned)
        return listOf(newest) + rows.filterNot {
            (it.source == entry.source && it.result == entry.result) ||
                (!it.pinned && previous != null && it == previous)
        }
    }


    // Persist newest first, even for pinned items. Unpinning restores the original age.
    internal fun retained(rows: List<HyRecord>): List<HyRecord> {
        var fixed = LIMIT
        var ordinary = LIMIT - rows.count { it.pinned }
        return rows.filter { if (it.pinned) fixed-- > 0 else ordinary-- > 0 }
    }

    internal fun ordered(rows: List<HyRecord>) = rows.sortedByDescending { it.pinned }

    internal const val ENABLED = "recent_translation_enabled"
    private fun preferences(ctx: Context) = ctx.getSharedPreferences("hy-languages", Context.MODE_PRIVATE)
    fun enabled(ctx: Context) = preferences(ctx).getBoolean(ENABLED, true)

    @Synchronized fun setEnabled(ctx: Context, enabled: Boolean) {
        preferences(ctx).edit().putBoolean(ENABLED, enabled).apply()
        refresh(ctx)
    }

    @Synchronized fun refresh(ctx: Context) {
        generation++
        if (enabled(ctx)) load(ctx) else state.value = emptyList()
    }

    fun load(ctx: Context) {
        if (enabled(ctx)) update(ctx, null)
    }

    /** Owned by one panel. Only io reads or mutates this field. */
    internal class Draft { internal var previous: HyRecord? = null }

    fun add(ctx: Context, source: String, result: String, draft: Draft? = null) {
        if (!enabled(ctx) || source.isBlank() || result.isBlank()) return
        val entry = HyRecord(source, result)
        update(ctx) { rows ->
            val prior = draft?.previous?.takeIf { source.startsWith(it.source) }
            val next = merge(rows, entry, prior)
            // Never replace a pre-existing record outside the current draft.
            draft?.previous = entry.takeUnless { rows.any { row -> row.source == source && row.result == result } }
            next
        }
    }

    fun remove(ctx: Context, row: HyRecord) = update(ctx) { it - row }
    fun toggle(ctx: Context, row: HyRecord) = update(ctx) { list ->
        list.map { if (it == row) row.copy(pinned = !row.pinned) else it }
    }
    fun clearRecent(ctx: Context) = update(ctx) { it.filter(HyRecord::pinned) }

    private fun update(ctx: Context, change: ((List<HyRecord>) -> List<HyRecord>)?) {
        val app = ctx.applicationContext
        val ticket = generation
        io.execute {
            if (ticket != generation || !enabled(app)) return@execute
            runCatching {
                val file = AtomicFile(File(app.noBackupFilesDir, "translation-history.json"))
                val data = try { JSONArray(file.readFully().toString(Charsets.UTF_8)) }
                    catch (_: java.io.FileNotFoundException) { JSONArray() }
                val rows = List(data.length()) { index ->
                    val item = data.getJSONArray(index)
                    HyRecord(item.getString(0),item.getString(1),item.optBoolean(2))
                }
                val next = retained(change?.invoke(rows) ?: rows)
                if (next != rows) {
                    val encoded = JSONArray()
                    next.forEach { encoded.put(JSONArray().put(it.source).put(it.result).put(it.pinned)) }
                    if (ticket != generation) return@execute
                    val stream = file.startWrite()
                    try {
                        stream.write(encoded.toString().toByteArray())
                        if (ticket != generation) {
                            file.failWrite(stream)
                            return@execute
                        }
                        file.finishWrite(stream)
                    } catch (e: Exception) {
                        file.failWrite(stream)
                        throw e
                    }
                }
                synchronized(this@HyHistory) {
                    if (ticket == generation) state.value = ordered(next)
                }
            }.onFailure { android.util.Log.w("HyHistory","History unavailable") }
        }
    }
}
