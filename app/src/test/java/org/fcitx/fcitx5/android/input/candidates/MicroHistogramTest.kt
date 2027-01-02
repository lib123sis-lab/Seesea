/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.core.MicroHistogram
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 真机性能门禁的测量口径。
 *
 * 总纲要的是「按键到候选首帧 P95≤16ms」。这条门禁此前无法在现场读出——profiler 只能看一次，
 * 而 [NineKeyPerf] 只记了计数/均值/最大值，分位算不出来。这里把 [MicroHistogram] 的分位语义
 * 锁死：档位上界必须覆盖真实样本，慢尾样本要被算进 P95，超量程样本要单独计数。
 */
class MicroHistogramTest {

    @Test
    fun emptyHistogramHasNoPercentile() {
        val histogram = MicroHistogram()
        assertEquals(0L, histogram.p95Micros())
        assertEquals(0L, histogram.overflows)
    }

    @Test
    fun uniformSamplesReportTheObservedValueNotTheBucketCeiling() {
        val histogram = MicroHistogram()
        repeat(100) { histogram.add(1_500L) }
        // 1500µs 落在 [1500, 1750) 这一档；档位上界 1750 会超过实测最大值，必须收敛到 1500。
        assertEquals(1_500L, histogram.p95Micros())
    }

    @Test
    fun slowTailPullsThePercentileOnlyWhenItExceedsFivePercent() {
        val histogram = MicroHistogram()
        repeat(95) { histogram.add(1_000L) }
        repeat(5) { histogram.add(10_000L) }
        // 95% 分位正好落在快档上界：10000µs 的尾巴占 5%，不含第 95 个样本之后的部分。
        assertEquals(1_250L, histogram.p95Micros())
        assertEquals(0L, histogram.overflows)

        histogram.add(10_000L)
        // 再加一个慢样本，快样本只占 95.05%−，95% 分位被推到慢档；
        // 慢档上界 10250 超过实测最大 10000，读数收敛到 10000。
        assertEquals(10_000L, histogram.p95Micros())
    }

    @Test
    fun percentileCeilsTheSampleCountSoSingleSamplesAreReported() {
        val histogram = MicroHistogram()
        histogram.add(500L)
        // 1 个样本时 95% 分位就是它自己，不能被 ceil 算成 0 而误报「没有数据」。
        assertEquals(500L, histogram.p95Micros())
    }

    @Test
    fun percentileIndexCeilsThenClampsToTheLastSample() {
        // ceil(0.95 * n) - 1：1 个样本是 0，20 个样本是第 19 个（0 基 18），100 个样本是 94。
        assertEquals(0L, MicroHistogram.percentileIndex(0L))
        assertEquals(0L, MicroHistogram.percentileIndex(1L))
        assertEquals(18L, MicroHistogram.percentileIndex(20L))
        assertEquals(19L, MicroHistogram.percentileIndex(21L))
        assertEquals(94L, MicroHistogram.percentileIndex(100L))
        // 上限是样本数 - 1，任何 count 都不能越界。
        for (count in 1L..200L) {
            assertTrue(MicroHistogram.percentileIndex(count) in 0L until count)
        }
    }

    @Test
    fun p95NeverExceedsTheObservedMaximum() {
        val histogram = MicroHistogram()
        repeat(30) { histogram.add(750L) }
        histogram.add(2_600L)
        val p95 = histogram.p95Micros()
        // 750µs 的档位上界是 1000µs；旧实现会报 1000 > 实测最大，这里必须以实测为准。
        assertTrue("p95=$p95 must not exceed the 2600µs maximum", p95 <= 2_600L)
        assertEquals(1_000L, p95)

        val allFast = MicroHistogram()
        repeat(30) { allFast.add(750L) }
        assertEquals(750L, allFast.p95Micros())
    }

    @Test
    fun samplesBeyondTheRangeAreCountedAsOverflowAndCapThePercentile() {
        val histogram = MicroHistogram()
        histogram.add(100_000L)
        assertEquals(1L, histogram.overflows)
        // 量程封顶 64ms：这类样本必然超预算，报成量程上界比报成 0 更安全。
        assertEquals(MicroHistogram.BUCKET_COUNT * MicroHistogram.BUCKET_MICROS, histogram.p95Micros())
    }

    @Test
    fun longEngineQueueKeepsSubMillisecondResolutionAndCountsOverflows() {
        val histogram = MicroHistogram(8192)
        repeat(94) { histogram.add(500L) }
        repeat(5) { histogram.add(1_021_810L) }
        histogram.add(Long.MAX_VALUE)
        assertEquals(1_022_000L, histogram.p95Micros())
        assertEquals(1L, histogram.overflows)
    }

    @Test
    fun negativeDurationsAreIgnored() {
        val histogram = MicroHistogram()
        histogram.add(-1L)
        assertEquals(0L, histogram.p95Micros())
        assertEquals(0L, histogram.overflows)
    }
}
