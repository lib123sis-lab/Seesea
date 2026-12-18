/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 九键「学习式模糊音」: the counters, the decay, the weight curve and the persistence format.
 *
 * Every case injects a tiny reading table and an in-memory [FuzzyPreference.Storage], so nothing
 * here touches SharedPreferences or the handwriting asset.
 */
class FuzzyPreferenceTest {

    private val day = 86_400_000L
    private val start = 1_700_000_000_000L

    private val readings = SyllableAligner.ReadingSource { char ->
        when (char) {
            '杭' -> listOf("háng")
            '州' -> listOf("zhōu")
            '汉' -> listOf("hàn")
            '寒' -> listOf("hán")
            '韩' -> listOf("hán")
            '洲' -> listOf("zhōu")
            '装' -> listOf("zhuāng")
            '山' -> listOf("shān")
            '南' -> listOf("nán")
            else -> null
        }
    }

    private class MapStorage(var content: String? = null) : FuzzyPreference.Storage {
        var writes = 0
        override fun read(): String? = content
        override fun write(content: String) {
            this.content = content
            writes++
        }
    }

    private fun newPreference(
        storage: MapStorage? = null,
        enabled: Boolean = true,
        now: () -> Long = { start },
    ): FuzzyPreference = FuzzyPreference(
        storage = storage,
        clock = now,
        initialEnabled = enabled,
    )

    @Test
    fun typingHanZhouTeachesTheAnAngPair() {
        val preference = newPreference()
        assertEquals(1, preference.observeTyped("hanzhou", "杭州", readings))
        val snapshot = preference.snapshot()
        assertEquals(1, snapshot.size)
        assertEquals(1.0, snapshot.getValue(FuzzyPair.FINAL_AN_ANG).count, 0.0)
        assertEquals(start, snapshot.getValue(FuzzyPair.FINAL_AN_ANG).lastUsedAt)
    }

    @Test
    fun exactTypingTeachesNothing() {
        val preference = newPreference()
        assertEquals(0, preference.observeTyped("hangzhou", "杭州", readings))
        assertTrue(preference.snapshot().isEmpty())
        assertEquals(0.0, preference.weightFor(FuzzyPair.FINAL_AN_ANG), 0.0)
    }

    @Test
    fun initialPairsAreLearnedSeparately() {
        val preference = newPreference()
        assertEquals(1, preference.observeTyped("zuang", "装", readings))
        assertEquals(1, preference.observeTyped("san", "山", readings))
        assertEquals(1, preference.observeTyped("lan", "南", readings))
        val snapshot = preference.snapshot()
        assertEquals(setOf(FuzzyPair.INITIAL_ZH_Z, FuzzyPair.INITIAL_SH_S, FuzzyPair.INITIAL_N_L), snapshot.keys)
        assertTrue(snapshot.keys.none { it == FuzzyPair.FINAL_AN_ANG })
    }

    @Test
    fun weightGrowsWithEvidenceAndSaturates() {
        val preference = newPreference()
        // Four different commits, each crossing `an/ang` once: repeating one code with one word is
        // deliberately de-duplicated, so the evidence has to come from distinct interactions.
        assertEquals(1, preference.observeTyped("hanzhou", "杭州", readings))
        val oneHit = preference.weightFor(FuzzyPair.FINAL_AN_ANG)
        assertEquals(1, preference.observeTyped("han", "杭", readings))
        assertEquals(1, preference.observeTyped("hanshan", "杭山", readings))
        assertEquals(1, preference.observeTyped("hanzhuang", "杭装", readings))
        val fourHits = preference.weightFor(FuzzyPair.FINAL_AN_ANG)
        assertEquals(4.0, preference.snapshot().getValue(FuzzyPair.FINAL_AN_ANG).count, 0.0)
        assertTrue(oneHit > 0.0)
        assertTrue(fourHits > oneHit)
        assertTrue(fourHits < 1.0)
        assertEquals(1.0 / 4.0, oneHit, 1e-9)
        assertEquals(4.0 / 7.0, fourHits, 1e-9)
    }

    @Test
    fun thirtyDaysHalveTheWeight() {
        var now = start
        val preference = newPreference(now = { now })
        preference.observeTyped("hanzhou", "杭州", readings)
        preference.observeTyped("han", "杭", readings)
        preference.observeTyped("hanshan", "杭山", readings)
        preference.observeTyped("hanzhuang", "杭装", readings)
        val fresh = preference.weightFor(FuzzyPair.FINAL_AN_ANG)
        now = start + 30 * day
        val afterMonth = preference.decayedSnapshot()[FuzzyPair.FINAL_AN_ANG]
        assertNotNull(afterMonth)
        assertEquals(2.0, afterMonth!!, 1e-9)
        val decayed = preference.weightFor(FuzzyPair.FINAL_AN_ANG)
        assertTrue(decayed < fresh)
        assertEquals(2.0 / 5.0, decayed, 1e-9)
        now = start + 365 * day
        assertTrue(preference.weightFor(FuzzyPair.FINAL_AN_ANG) < 0.01)
    }

    @Test
    fun weightForSyllablesUsesThePairTheyCross() {
        val preference = newPreference()
        preference.observeTyped("han", "杭", readings)
        val pairWeight = preference.weightFor(FuzzyPair.FINAL_AN_ANG)
        assertTrue(pairWeight > 0.0)
        assertEquals(pairWeight, preference.weightFor("han", "hang"), 1e-9)
        // Same syllable: nothing crossed, so nothing is boosted.
        assertEquals(0.0, preference.weightFor("han", "han"), 0.0)
        // A pair that was never seen.
        assertEquals(0.0, preference.weightFor("en", "eng"), 0.0)
    }

    @Test
    fun keyWeightAndProviderAgree() {
        val preference = newPreference()
        preference.observeTyped("han", "杭", readings)
        val byPair = preference.weightFor(FuzzyPair.FINAL_AN_ANG)
        assertEquals(byPair, preference.weightFor(FuzzyPair.FINAL_AN_ANG.key), 1e-9)
        assertEquals(byPair, preference.weightProvider()(FuzzyPair.FINAL_AN_ANG.key), 1e-9)
        assertEquals(0.0, preference.weightFor("total_unknown_pair"), 0.0)
    }

    @Test
    fun disabledPreferenceRecordsNothing() {
        val storage = MapStorage()
        val preference = newPreference(storage = storage, enabled = false)
        assertEquals(0, preference.observeTyped("hanzhou", "杭州", readings))
        assertTrue(preference.snapshot().isEmpty())
        assertNull(storage.content)
        // Turning it back on starts learning again.
        preference.enabled = true
        assertEquals(1, preference.observeTyped("hanzhou", "杭州", readings))
    }

    @Test
    fun countersSurviveARoundTrip() {
        val storage = MapStorage()
        val first = newPreference(storage = storage)
        first.observeTyped("hanzhou", "杭州", readings)
        first.observeTyped("zuang", "装", readings)
        val exported = first.exportTsv()
        assertTrue(exported.contains(FuzzyPair.FINAL_AN_ANG.key))
        assertTrue(exported.contains(FuzzyPair.INITIAL_ZH_Z.key))

        val second = newPreference(storage = storage)
        val snapshot = second.snapshot()
        assertEquals(2, snapshot.size)
        assertEquals(1.0, snapshot.getValue(FuzzyPair.FINAL_AN_ANG).count, 0.0)
        assertEquals(start, snapshot.getValue(FuzzyPair.INITIAL_ZH_Z).lastUsedAt)
    }

    @Test
    fun mergeSumsCountersAndIgnoresJunk() {
        val source = newPreference()
        source.observeTyped("hanzhou", "杭州", readings)
        val exported = source.exportTsv()

        val target = newPreference()
        assertEquals(1, target.mergeTsv(exported))
        assertEquals(1.0, target.snapshot().getValue(FuzzyPair.FINAL_AN_ANG).count, 0.0)
        target.mergeTsv(exported)
        assertEquals(2.0, target.snapshot().getValue(FuzzyPair.FINAL_AN_ANG).count, 0.0)

        // Unknown pair keys, wrong column counts and non-numeric counts are skipped, not fatal.
        assertEquals(0, target.mergeTsv("not_a_pair\t3\t0\ninitial_zh_z\tNaN\t0\ninitial_zh_z\t1\n"))
        assertEquals(2.0, target.snapshot().getValue(FuzzyPair.FINAL_AN_ANG).count, 0.0)
    }

    @Test
    fun repeatedCommitIsCountedOnce() {
        val preference = newPreference()
        assertEquals(1, preference.observeTyped("hanzhou", "杭州", readings))
        assertEquals(0, preference.observeTyped("hanzhou", "杭州", readings))
        assertEquals(1.0, preference.snapshot().getValue(FuzzyPair.FINAL_AN_ANG).count, 0.0)
        // A different commit is new evidence again (this one crosses `an/ang` on 杭 as well).
        assertEquals(1, preference.observeTyped("hanzhou", "杭洲", readings))
        assertEquals(2.0, preference.snapshot().getValue(FuzzyPair.FINAL_AN_ANG).count, 0.0)
    }

    @Test
    fun badInputsAreIgnored() {
        val preference = newPreference()
        assertEquals(0, preference.observeTyped("", "杭州", readings))
        assertEquals(0, preference.observeTyped("han8", "杭州", readings))
        assertEquals(0, preference.observeTyped("hanzhou", "", readings))
        assertEquals(0, preference.observeTyped("hanzhou", "未知", readings))
        assertTrue(preference.snapshot().isEmpty())
    }

    @Test
    fun emptyReadingsAreIgnored() {
        val preference = newPreference()
        val empty = SyllableAligner.ReadingSource { emptyList() }
        assertEquals(0, preference.observeTyped("hanzhou", "杭州", empty))
        val nulls = SyllableAligner.ReadingSource { null }
        assertEquals(0, preference.observeTyped("hanzhou", "杭州", nulls))
        assertTrue(preference.snapshot().isEmpty())
    }

    @Test
    fun clearDropsEverything() {
        val storage = MapStorage()
        val preference = newPreference(storage = storage)
        preference.observeTyped("hanzhou", "杭州", readings)
        preference.clear()
        assertTrue(preference.snapshot().isEmpty())
        assertTrue(preference.decayedSnapshot().isEmpty())
        assertEquals("", storage.content)
        assertEquals(0.0, preference.weightFor(FuzzyPair.FINAL_AN_ANG), 0.0)
    }

    @Test
    fun mapOverloadMatchesTheReadingSourceOverload() {
        val bySource = newPreference()
        bySource.observeTyped("hanzhou", "杭州", readings)
        val byMap = newPreference()
        byMap.observeTyped("hanzhou", "杭州", mapOf('杭' to listOf("háng"), '州' to listOf("zhōu")))
        assertEquals(bySource.snapshot(), byMap.snapshot())
    }
}
