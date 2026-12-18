/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import java.util.Locale

/**
 * P2 只读诊断：一张 `digits -> words` 词表的**桶形态**。
 *
 * 桶 = 一个数字键（`97`、`97767`）；桶长 = 该键下的词数。这几个数字回答的是同一个问题：
 * `t9-index` / `t9-full` 这两张常驻表（几百万字符）值不值得改成 mmap。只用于日志和报告，
 * 不参与按键路径，也不缓存。
 */
internal class NineKeyBucketStats(
    val buckets: Int,
    val words: Int,
    val maxBucket: Int,
) {
    /** 平均桶长；空表返回 0，方便日志直接打印。 */
    val averageBucket: Double
        get() = if (buckets == 0) 0.0 else words.toDouble() / buckets

    /** `buckets=201277 words=802073 avg=3.98 max=32` */
    fun describe(): String = String.format(
        Locale.ROOT,
        "buckets=%d words=%d avg=%.2f max=%d",
        buckets, words, averageBucket, maxBucket
    )

    companion object {
        val EMPTY = NineKeyBucketStats(0, 0, 0)

        /** 合并若干张表（diagnostics 的 `total` 行）：桶数/词数相加，最大桶长取最大。 */
        fun sum(stats: List<NineKeyBucketStats>): NineKeyBucketStats {
            var buckets = 0
            var words = 0
            var maxBucket = 0
            for (stat in stats) {
                buckets += stat.buckets
                words += stat.words
                if (stat.maxBucket > maxBucket) maxBucket = stat.maxBucket
            }
            return NineKeyBucketStats(buckets, words, maxBucket)
        }
    }
}
