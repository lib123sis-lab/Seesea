package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 九键学习加成（读写双轨的读侧）。
 *
 * 这里锁三件事：加成真的改变可见顺序；精确码不被前缀词挤掉；没有可用数据时零开销原样返回。
 */
class NineKeyLearnedBoostTest {

    private fun ranked(vararg items: Triple<String, String, Double>) =
        items.map { (word, code, score) -> NineKeyRanking.Ranked(word, code, score, Source.PREFIX) }

    @Test
    fun boostPromotesLearnedWordWithinTheSameSource() {
        val list = ranked(
            Triple("很", "24", 1.0),
            Triple("好", "24", 0.8),
        )
        val out = NineKeyLearnedBoost.apply(list, "24") { word, _ ->
            if (word == "好") 0.5 else 0.0
        }
        assertEquals(listOf("好", "很"), out.map { it.word })
        assertEquals(1.3, out.first { it.word == "好" }.score, 1e-9)
    }

    @Test
    fun exactCandidateKeepsTheTopSlotEvenWithMaxBoost() {
        val list = listOf(
            NineKeyRanking.Ranked("和", "24", 2.0, Source.EXACT),
            NineKeyRanking.Ranked("很", "24", 0.9, Source.PREFIX),
        )
        val out = NineKeyLearnedBoost.apply(list, "24") { word, _ ->
            if (word == "很") NineKeyLearnedBoost.MAX_BOOST else 0.0
        }
        assertEquals("和", out.first().word)
        val prefix = out.first { it.word == "很" }
        assertTrue("前缀词分数必须低于精确码：${prefix.score}", prefix.score < 2.0)
    }

    @Test
    fun noBoostReturnsTheSameInstance() {
        val list = ranked(Triple("很", "24", 1.0), Triple("好", "24", 0.8))
        assertSame(list, NineKeyLearnedBoost.apply(list, "24") { _, _ -> 0.0 })
    }

    @Test
    fun blankOrNonNumericCodeIsANoOp() {
        val list = ranked(Triple("很", "24", 1.0), Triple("好", "24", 0.8))
        assertSame(list, NineKeyLearnedBoost.apply(list, "") { _, _ -> 1.0 })
        assertSame(list, NineKeyLearnedBoost.apply(list, "abc") { _, _ -> 1.0 })
    }

    @Test
    fun singleCandidateIsANoOp() {
        val list = ranked(Triple("很", "24", 1.0))
        assertSame(list, NineKeyLearnedBoost.apply(list, "24") { _, _ -> 1.0 })
    }

    @Test
    fun onlyDigitsReachTheBoostFunction() {
        val list = ranked(Triple("很", "24", 1.0), Triple("好", "24", 0.8))
        val codes = LinkedHashSet<String>()
        NineKeyLearnedBoost.apply(list, "24 6") { _, code ->
            codes += code
            0.0
        }
        assertEquals(setOf("246"), codes)
    }

    @Test
    fun throwingOrNonFiniteBoostsAreTreatedAsZero() {
        val list = ranked(Triple("很", "24", 1.0), Triple("好", "24", 0.8))
        assertSame(list, NineKeyLearnedBoost.apply(list, "24") { _, _ -> Double.NaN })
        assertSame(list, NineKeyLearnedBoost.apply(list, "24") { _, _ -> Double.POSITIVE_INFINITY })
        assertSame(list, NineKeyLearnedBoost.apply(list, "24") { _, _ ->
            throw IllegalStateException("usage.tsv 损坏")
        })
        // 负的有限值不再是「忽略」，而是 E3 的跳过惩罚通道（见 NegativeLearningTest）。
        val penalized = NineKeyLearnedBoost.apply(list, "24") { _, _ -> -NineKeyLearnedBoost.MAX_PENALTY }
        assertEquals(1.0 - NineKeyLearnedBoost.MAX_PENALTY, penalized.first().score, 1e-9)
    }

    @Test
    fun resortingKeepsFuzzyOutOfTheTopThree() {
        // 学习加成后重排也必须保留 rank() 的不变式：模糊命中不得进前三。
        // 否则「上过 5463，再打 546」时，5463 的模糊词会被学习加成顶到精确词前面。
        val ranked = listOf(
            NineKeyRanking.Ranked("甲", "1", 3.0, Source.EXACT),
            NineKeyRanking.Ranked("乙", "2", 2.9, Source.EXACT),
            NineKeyRanking.Ranked("丙", "3", 2.8, Source.PREFIX),
            NineKeyRanking.Ranked("丁", "4", 2.7, Source.PREFIX),
            NineKeyRanking.Ranked("模糊", "5", 2.0, Source.FUZZY),
        )
        val boosted = ranked.map { if (it.word == "模糊") it.copy(score = 9.0) else it }
        val out = NineKeyRanking.sortByScore(boosted)
        assertEquals(listOf("甲", "乙", "丙"), out.take(3).map { it.word })
        assertEquals("模糊", out[3].word)
    }

    @Test
    fun boostIsCappedAtTheDocumentedMaximum() {
        val list = ranked(Triple("很", "24", 1.0), Triple("好", "24", 0.9))
        val out = NineKeyLearnedBoost.apply(list, "24") { word, _ ->
            if (word == "好") 99.0 else 0.0
        }
        assertEquals(0.9 + NineKeyLearnedBoost.MAX_BOOST, out.first().score, 1e-9)
    }
}
