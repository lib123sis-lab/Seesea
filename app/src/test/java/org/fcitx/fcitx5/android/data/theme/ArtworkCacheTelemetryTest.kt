/*
 * SPDX-License-Identifier: GPL-3.0-only
 */
package org.fcitx.fcitx5.android.data.theme

import org.fcitx.fcitx5.android.data.theme.ArtworkCacheTelemetry.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ArtworkCacheTelemetryTest {

    @Before
    fun reset() {
        ArtworkCacheTelemetry.reset()
    }

    @Test
    fun countsHitsAndMissesPerKind() {
        ArtworkCacheTelemetry.hit(Kind.STICKER)
        ArtworkCacheTelemetry.hit(Kind.STICKER)
        ArtworkCacheTelemetry.miss(Kind.STICKER)
        ArtworkCacheTelemetry.miss(Kind.CHARACTER_SHEET)

        assertEquals(2L, ArtworkCacheTelemetry.hits(Kind.STICKER))
        assertEquals(1L, ArtworkCacheTelemetry.misses(Kind.STICKER))
        assertEquals(0L, ArtworkCacheTelemetry.hits(Kind.CHARACTER_SHEET))
        assertEquals(1L, ArtworkCacheTelemetry.misses(Kind.CHARACTER_SHEET))
        assertEquals(0L, ArtworkCacheTelemetry.hits(Kind.CHARACTER_POSE))
    }

    @Test
    fun snapshotNamesEveryKindAndHitRate() {
        ArtworkCacheTelemetry.hit(Kind.CHARACTER_POSE)

        val snapshot = ArtworkCacheTelemetry.snapshot()

        assertTrue(snapshot.contains(Kind.STICKER.name))
        assertTrue(snapshot.contains(Kind.CHARACTER_POSE.name))
        assertTrue(snapshot.contains(Kind.CHARACTER_SHEET.name))
        assertTrue(snapshot.contains("100.0%"))
    }

    @Test
    fun resetClearsCounters() {
        ArtworkCacheTelemetry.hit(Kind.STICKER)
        ArtworkCacheTelemetry.reset()

        assertEquals(0L, ArtworkCacheTelemetry.hits(Kind.STICKER))
        assertEquals(0L, ArtworkCacheTelemetry.misses(Kind.STICKER))
    }
}
