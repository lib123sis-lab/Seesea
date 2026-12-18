// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.learning

/**
 * Portable C2 statistics contract shared by the backup layer and the input engine.
 *
 * The parser lives in `input/learning`; it is installed once during startup so that
 * `data/backup` never has to import the input layer.
 */
object LearningStateContract {

    const val MAX_STATE_BYTES = 128 * 1024

    @Volatile
    private var parser: ((ByteArray) -> Int)? = null

    /** Replaces the active parser; call once from application startup. */
    fun install(parser: (ByteArray) -> Int) {
        this.parser = parser
    }

    /** Validates a portable state blob and returns its record count. */
    fun recordCount(bytes: ByteArray): Int =
        (parser ?: throw IllegalStateException("纠偏记录校验器尚未初始化")).invoke(bytes)
}
