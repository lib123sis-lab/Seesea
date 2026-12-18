/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lexicon.ninekey

/** Sorted exact codes for the full nine-key dictionary. */
internal interface NineKeyAllKeys {
    val size: Int
    fun lengthAt(index: Int): Int
    fun compareAt(index: Int, query: String): Int
    fun startsWith(index: Int, prefix: String): Boolean
    fun budgetBytes(): Long

    class Text(private val keys: Array<String>) : NineKeyAllKeys {
        override val size get() = keys.size
        override fun lengthAt(index: Int) = keys[index].length
        override fun compareAt(index: Int, query: String) = keys[index].compareTo(query)
        override fun startsWith(index: Int, prefix: String) = keys[index].startsWith(prefix)
        override fun budgetBytes() = keys.sumOf { 40L + 2L * it.length }
    }

    /** ASCII digits in one shared array instead of one String plus backing array per code. */
    class Compact(private val digits: ByteArray, private val starts: IntArray) : NineKeyAllKeys {
        override val size get() = starts.size - 1
        override fun lengthAt(index: Int) = starts[index + 1] - starts[index]

        override fun compareAt(index: Int, query: String): Int {
            val length = lengthAt(index)
            val difference = compareDigits(starts[index], query, minOf(length, query.length))
            return if (difference != 0) difference else length - query.length
        }

        override fun startsWith(index: Int, prefix: String): Boolean =
            lengthAt(index) >= prefix.length && compareDigits(starts[index], prefix, prefix.length) == 0

        private fun compareDigits(start: Int, query: String, length: Int): Int {
            for (position in 0 until length) {
                val difference = digits[start + position].toInt() - query[position].code
                if (difference != 0) return difference
            }
            return 0
        }

        // Charge the legacy String estimate so the same bucket workload exercises the same LRU.
        override fun budgetBytes(): Long = 40L * size + 2L * starts.last()
    }

    companion object {
        val EMPTY: NineKeyAllKeys = Text(emptyArray())
    }
}
