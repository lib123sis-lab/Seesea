// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** REL-1: randomized invariants for the merged candidate strip. */
class CandidateMergePropertyTest {

    @Test
    fun randomizedMergeInvariants() {
        val random = Random(0x5EED_2026L)
        repeat(300) {
            val localSize = random.nextInt(7)
            val engineSize = random.nextInt(9)
            val local = (0 until localSize).map { "L$it" }
            val pool = local + (0 until engineSize).map { "E${random.nextInt(12)}" }
            val engineTexts = Array(engineSize) { pool[random.nextInt(pool.size)] }
            var next = random.nextInt(3)
            val engineIndices = IntArray(engineSize) { next.also { next += 1 + random.nextInt(3) } }
            val engineTotal = random.nextInt(21)

            val merged = CandidateMerge.merge(local, engineTexts, engineIndices, engineTotal)

            assertEquals(merged.texts.size, merged.nativeIndices.size)
            assertTrue(merged.total >= merged.texts.size)
            assertTrue(merged.total <= maxOf(engineTotal + localSize, merged.texts.size))
            assertEquals(localSize, merged.texts.take(localSize).size)
            local.forEachIndexed { index, text ->
                assertEquals(text, merged.texts[index])
                assertEquals(-1 - index, merged.nativeIndices[index])
            }
            val keptEngine = engineTexts.count { it !in local }
            assertEquals(localSize + keptEngine, merged.texts.size)
            assertEquals(localSize, merged.texts.take(localSize).toSet().size)
            for (i in engineTexts.indices) {
                if (engineTexts[i] in local) continue
                assertTrue(merged.texts.contains(engineTexts[i]))
            }
        }
    }
}