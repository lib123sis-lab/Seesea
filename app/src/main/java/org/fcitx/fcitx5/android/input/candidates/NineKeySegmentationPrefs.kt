/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import androidx.core.content.edit

/**
 * A: 用户锁定过的切分（数字串 -> 音节首字母序列）。
 *
 * 同一数字串下，命中锁定的切分永远排在第一位；最多保留 [NineKeySegmentationMemory.CAPACITY]
 * 条，超出的按最近最少使用淘汰。存储放在独立 SharedPreferences 中，键盘输入路径只读内存，
 * 写入发生在长按面板的点击里。
 */
internal object NineKeySegmentationPrefs {
    const val FILE = "nine-key-segmentation"
    const val KEY_LOCKS = "locks"

    fun lock(context: Context, code: String, initials: String) {
        if (code.isEmpty() || initials.isEmpty()) return
        val memory = memory(context)
        memory.lock(code, initials)
        prefs(context).edit { putString(KEY_LOCKS, memory.encode()) }
    }

    fun initialsFor(context: Context, code: String): String? {
        if (code.isEmpty()) return null
        return memory(context).initialsFor(code)
    }

    fun unlock(context: Context, code: String) {
        val memory = memory(context)
        if (!memory.remove(code)) return
        prefs(context).edit { putString(KEY_LOCKS, memory.encode()) }
    }

    fun isLocked(context: Context, code: String, initials: String): Boolean =
        !initials.isEmpty() && initialsFor(context, code) == initials

    /** Input path reads this on every publish, so keep the decoded LRU until the raw blob changes. */
    @Volatile
    private var cachedRaw: String? = null

    @Volatile
    private var cachedMemory: NineKeySegmentationMemory? = null

    private fun memory(context: Context): NineKeySegmentationMemory {
        val raw = prefs(context).getString(KEY_LOCKS, null).orEmpty()
        if (raw == cachedRaw) {
            cachedMemory?.let { return it }
        }
        val decoded = NineKeySegmentationMemory.decode(raw)
        cachedRaw = raw
        cachedMemory = decoded
        return decoded
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

/**
 * 纯内存、可单测的 LRU 表。编码格式为每行 `code\tinitials`，最后一行是最近使用。
 * 读取会刷新 LRU 顺序，但只有 [lock] 需要写回。
 */
internal class NineKeySegmentationMemory private constructor(
    private val entries: LinkedHashMap<String, String>
) {
    companion object {
        const val CAPACITY = 200

        fun decode(raw: String): NineKeySegmentationMemory {
            val entries = LinkedHashMap<String, String>(CAPACITY, 0.75f, true)
            raw.lineSequence().forEach { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.lastIndex) return@forEach
                entries[line.substring(0, tab)] = line.substring(tab + 1)
            }
            return NineKeySegmentationMemory(entries)
        }
    }

    fun lock(code: String, initials: String) {
        if (code.isEmpty() || initials.isEmpty()) return
        entries.remove(code)
        entries[code] = initials
        while (entries.size > CAPACITY) {
            val eldest = entries.entries.iterator()
            if (!eldest.hasNext()) break
            eldest.next()
            eldest.remove()
        }
    }

    fun initialsFor(code: String): String? = entries[code]

    fun remove(code: String): Boolean = entries.remove(code) != null

    fun size(): Int = entries.size

    fun encode(): String = buildString {
        entries.forEach { (code, initials) ->
            if (isNotEmpty()) append('\n')
            append(code).append('\t').append(initials)
        }
    }
}
