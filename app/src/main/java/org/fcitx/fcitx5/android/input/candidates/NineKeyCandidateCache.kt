/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * 256：同一个 digit buffer 的扩展候选只算一次。
 *
 * 展开窗会对同一个 buffer 反复请求 48/24 条深度前缀候选（用户点开、收起、再点开），而
 * [NineKeyFull.appendPrefix] / [NineKeyTable.appendPrefixWords] 各自是一次 O(keys) 的扫描。
 * 这个 LRU 缓存按 `(digits, max)` 记住扫描结果，命中时只做一次 addAll；容量 32 足够覆盖
 * 一次会话里用户实际回看的几个 buffer，同时不会随会话长度无界增长（275）。
 *
 * 线程安全：键盘可能从主线程和后台线程同时查询，内部用 `synchronized` 保护。缓存值按不可变
 * 列表保存，调用方只能读取；需要追加时自行 addAll。表对象本身是不可变的（加载完成后不再
 * 变化），所以按表实例持有缓存不会读到过期数据。
 */
internal class NineKeyCandidateCache(private val capacity: Int = DEFAULT_CAPACITY) {

    data class Key(val digits: String, val max: Int)

    private val entries = object : LinkedHashMap<Key, List<String>>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, List<String>>): Boolean =
            size > capacity
    }

    private var hitCount = 0
    private var missCount = 0

    fun get(key: Key): List<String>? = synchronized(this) {
        val cached = entries[key]
        if (cached == null) {
            missCount++
            null
        } else {
            hitCount++
            cached
        }
    }

    /** 缓存值必须是调用方不再修改的列表。 */
    fun put(key: Key, values: List<String>) {
        synchronized(this) {
            entries[key] = values
        }
    }

    fun size(): Int = synchronized(this) { entries.size }

    fun hits(): Int = synchronized(this) { hitCount }

    fun misses(): Int = synchronized(this) { missCount }

    fun clear() {
        synchronized(this) {
            entries.clear()
            hitCount = 0
            missCount = 0
        }
    }

    companion object {
        /** 256/275：一次会话里用户回看的 buffer 通常不超过几个，32 是上限也是防累积的记忆值。 */
        const val DEFAULT_CAPACITY = 32
    }
}

/**
 * 279：`t9-full` 前缀补齐的「词 + 读音」对缓存。
 *
 * 字符串列表缓存 [NineKeyCandidateCache] 只存词，因为读音列必须与调用方列表一一对应；
 * 但真实打字里同一个不完整拼音会被连问多次（普通候选 32 条 + 展开窗 48 条 + 深扫 48 条），
 * 每次都重走 512 键的 walk 并重排一次。这里把排好序的词/读音对整体缓存起来，命中时按同样
 * 的去重/截断规则重放，语义与未命中完全一致。
 */
internal class NineKeyPairCache(private val capacity: Int = DEFAULT_CAPACITY) {

    data class Key(val digits: String, val max: Int)

    private val entries =
        object : LinkedHashMap<Key, List<Pair<String, String>>>(capacity, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<Key, List<Pair<String, String>>>
            ): Boolean = size > capacity
        }

    private var hitCount = 0
    private var missCount = 0

    fun get(key: Key): List<Pair<String, String>>? = synchronized(this) {
        val cached = entries[key]
        if (cached == null) {
            missCount++
            null
        } else {
            hitCount++
            cached
        }
    }

    /** 缓存值必须是调用方不再修改的列表。 */
    fun put(key: Key, values: List<Pair<String, String>>) {
        synchronized(this) {
            entries[key] = values
        }
    }

    fun size(): Int = synchronized(this) { entries.size }

    fun hits(): Int = synchronized(this) { hitCount }

    fun misses(): Int = synchronized(this) { missCount }

    fun clear() {
        synchronized(this) {
            entries.clear()
            hitCount = 0
            missCount = 0
        }
    }

    companion object {
        const val DEFAULT_CAPACITY = 32
    }
}
