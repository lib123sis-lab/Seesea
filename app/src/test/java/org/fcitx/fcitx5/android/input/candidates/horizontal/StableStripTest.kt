// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class StableStripTest {
    @Test fun exactReadingDisplacesPartialFirstPageAndSurvivesSubsequentRefresh() {
        for ((code, phrase) in listOf("nihao" to "你好", "woqu" to "我去", "yiqishenghuo" to "一起生活",
            "nizaihangzhouma" to "你在杭州吗", "xvyuanxing" to "许愿星")) {
            for (visible in listOf(0, 1, 4)) {
                val state = StableStrip()
                val first = phrase.take(1)
                val partial = arrayOf(first, "好")
                state.apply(code, partial, partial.copyOf(), intArrayOf(1, 2))
                state.displayed(code, partial)
                val ranked = arrayOf(phrase, first, "好")
                val ids = intArrayOf(-42, 3, 4)
                state.apply(code, partial, ranked, ids, visible, authoritativeHead = phrase)
                assertEquals(phrase, ranked.first())
                assertEquals(-42, ids.first())
                state.displayed(code, ranked)
                val refreshed = arrayOf(first, "好", phrase)
                val current = intArrayOf(6, 7, 8)
                state.apply(code, refreshed.copyOf(), refreshed, current, visible)
                assertEquals(phrase, refreshed.first())
                assertEquals(8, current.first())
            }
        }
    }

    @Test fun localPageBeforeNativeDeliveryProtectsItsDisplayedWordAndUsesFreshTickets() {
        val state = StableStrip()
        repeat(1000) { i ->
            val code = if (i % 2 == 0) "yiqishenghuo" else "woqu"
            val leader = if (i % 2 == 0) "一起生活" else "我去"
            val local = arrayOf(leader.take(1), leader)
            state.apply(code, emptyArray(), local, intArrayOf(-2, -3))
            state.displayed(code, local.reversedArray())
            val incoming = arrayOf(leader.take(1), "好", leader)
            val ids = intArrayOf(5, 7, 50 + i)
            state.apply(code, incoming.copyOf(), incoming, ids)
            assertEquals(leader, incoming[0])
            assertEquals(50 + i, ids[0])
            state.reset()
        }
    }

    @Test fun freshEngineFrameBeforeLayoutCannotReplaceDisplayedPhraseWithOneSyllable() {
        val state = StableStrip()
        val random = kotlin.random.Random(426)
        repeat(1000) { revision ->
            val phrase = if (revision % 2 == 0) "一起生活" else "我去"
            val code = if (revision % 2 == 0) "yiqishenghuo" else "woqu"
            val original = arrayOf(phrase.take(1), phrase, "字")
            state.apply(code, original, original.copyOf(), intArrayOf(3, 4, 5))
            state.displayed(code, arrayOf(phrase, "字"))
            val words = arrayOf(if (revision % 3 == 0) "里" else phrase.dropLast(1), "好", phrase, "字")
            val ids = IntArray(4) { random.nextInt(100, 10000) }
            val fresh = words.zip(ids.toTypedArray()).toMap()
            state.apply(code, words.copyOf(), words, ids)
            assertEquals(phrase, words.first())
            assertEquals("好", words[2])
            for (i in words.indices) assertEquals(fresh.getValue(words[i]), ids[i])
            state.reset()
        }
    }

    @Test fun lateScorerPreservesActualDisplayedOrderAndLiveTickets() {
        val state = StableStrip()
        val page = arrayOf("干", "感")
        state.apply("gan", page, arrayOf("杭州东站", "干"), intArrayOf(-1, 5))
        state.displayed("gan", page)
        val shown = arrayOf("感", "干", "敢")
        val ids = intArrayOf(70, 80, 90)
        state.apply("gan", page, shown, ids, 2)
        assertEquals(listOf("干", "感", "敢"), shown.toList())
        assertEquals(listOf(80, 70, 90), ids.toList())
    }

    @Test fun shortProductsAndCompoundContractions() {
        val names = org.fcitx.fcitx5.android.input.candidates.EnglishNames
        assertEquals("我用AI", names.mixed("woyongai"))
        assertEquals("打开USB", names.mixed("dakaiusb"))
        assertEquals(null, names.mixed("wodeai"))
        assertEquals("我在用iPhone", names.mixed("wozaiyongiphone"))
        assertEquals("wouldn't've", EnglishContractions.offers("wouldn’tve").single())
        assertTrue(EnglishContractions.offers("wouldn’t’ve").isEmpty())
    }

    @Test fun repeatedSyllablesKeepShorterChoicesAndNativeTickets() {
        val words = arrayOf("哈哈哈哈", "哈哈蛤蛤", "蛤蛤哈哈", "哈", "哈哈", "哈哈哈")
        val ids = intArrayOf(0, 1, 2, 5, 4, -150000)
        val ranked = StripPromotion.repeatBackups("hahahaha", words, ids)
        assertEquals(listOf("哈哈哈哈", "哈哈哈", "哈哈", "哈哈蛤蛤", "蛤蛤哈哈", "哈"), ranked.first.toList())
        assertEquals(listOf(0, -150000, 4, 1, 2, 5), ranked.second.toList())
        assertSame(words, StripPromotion.repeatBackups("hahaxaha", words, ids).first)
        assertSame(words, StripPromotion.repeatBackups("hhhh", words, ids).first)
        assertSame(words, StripPromotion.repeatBackups("hahahaha", words, intArrayOf()).first)
        assertEquals("哈哈蛤蛤", words[1])
    }

    @Test fun learnedMoveKeepsCurrentTicketsWithoutMutatingPriorFrame() {
        val words = arrayOf("我们", "周末", "外卖")
        val ids = intArrayOf(2, 1, -8)
        val moved = StripPromotion.move(words, ids, 2, 1)
        assertEquals(listOf("我们", "外卖", "周末"), moved.first.toList())
        assertEquals(listOf(2, -8, 1), moved.second.toList())
        assertEquals(listOf(2, 1, -8), ids.toList())
        assertEquals("外卖", words.last())
    }

    @Test fun lateGuessCannotExtendAnAlreadyShownWordBeforeLayout() {
        val policy = StableStrip()
        policy.apply("taishn", arrayOf("泰山"), arrayOf("泰山"), intArrayOf(4))
        val next = arrayOf("泰山你", "泰山", "泰顺")
        val ids = intArrayOf(3, -8, 6)
        policy.apply("taishn", next.copyOf(), next, ids)
        assertEquals(listOf("泰山", "泰山你", "泰顺"), next.toList())
        assertEquals(listOf(-8, 3, 6), ids.toList())
        val exact = arrayOf("泰山南", "泰山")
        policy.apply("taishn", exact.copyOf(), exact, intArrayOf(1, 2), authoritativeHead = "泰山南")
        assertEquals("泰山南", exact.first())
        policy.reset()
        policy.apply("taishn", exact.copyOf(), exact, intArrayOf(1, 2))
        assertEquals("泰山南", exact.first())
    }

    @Test fun preserveMeasuredViewportAcrossEngineRefresh() {
        val policy = StableStrip()
        val page = arrayOf("生","声","省","升","胜","圣")
        policy.apply("sheng",page,page.copyOf(),IntArray(6) { it })
        val refreshed = page.reversedArray()
        val ids = IntArray(6) { it + 10 }
        policy.apply("sheng",refreshed.copyOf(),refreshed,ids,5)
        assertEquals(page.toList(),refreshed.toList())
        assertEquals(listOf(15,14,13,12,11,10),ids.toList())
    }

    @Test fun fullCorrectionDoesNotReusePrefixTicket() {
        val matches = org.fcitx.fcitx5.android.input.candidates.CommonReadings.Matches(
            emptyList(), emptyList(), listOf("满意"), repeatedKey = "满意")
        val input = listOf("慢", "妈", "满意")
        val (words, ids) = ReadingPresentation.merge(matches, input,
            input.withIndex().associate { it.value to it.index }, intArrayOf(8, 9, 10), -115000, false, false)
        assertEquals(listOf("慢", "满意", "妈"),words.toList())
        assertEquals(listOf(8,-115000,9),ids.toList())
    }

    @Test fun keepVisibleOrderAndFreshTickets() {
        val policy = StableStrip()
        val page = arrayOf("夸克","跨科")
        policy.apply("kuake",page,page.copyOf(),intArrayOf(0,1))
        val words = arrayOf("跨克","跨科","夸克")
        val ids = intArrayOf(2,1,-8)
        policy.apply("kuake",page,words,ids)
        assertEquals(listOf("夸克","跨科","跨克"), words.toList())
        assertEquals(listOf(-8,1,2),ids.toList())
        val later = arrayOf("跨科","夸克")
        policy.apply("kuake",page.copyOf(),later,intArrayOf(0,1))
        assertEquals("夸克",later.first())
        val different = arrayOf("跨科","夸克")
        policy.apply("kuake",different.copyOf(),different,intArrayOf(0,1))
        assertEquals("跨科",different.first())
        policy.apply("manyi",page,arrayOf("满意","蛮夷"),intArrayOf(0,1))
        val hidden = arrayOf("满溢","蛮夷")
        policy.apply("manyi",page,hidden,intArrayOf(-2,1))
        assertEquals(listOf("蛮夷","满溢"),hidden.toList())
    }

    @Test fun offerContractionsOnlyWhileTypingPronouns() {
        assertEquals("I'm",EnglishContractions.offers("i").first())
        assertEquals("you're",EnglishContractions.offers("you").first())
        assertEquals("we'll",EnglishContractions.offers("wel").single())
        assertEquals("it's", EnglishContractions.offers("it").first())
        assertEquals("She's",EnglishContractions.offers("She").first())
        assertEquals("THEY'RE",EnglishContractions.offers("THEY").first())
        assertEquals("Don't",EnglishContractions.offers("Dont").single())
        assertEquals("SHOULDN'T",EnglishContractions.offers("SHOULDNT").single())
        assertEquals("GitHub",EnglishContractions.offers("github").single())
        assertEquals("Thanks", EnglishContractions.offers("Thabks").single())
        assertEquals("address", EnglishContractions.offers("adress").single())
        assertEquals("RECEIVE", EnglishContractions.offers("RECIEVE").single())
        assertEquals("hello", EnglishContractions.offers("helllo").single())
        assertEquals("Colour", EnglishContractions.offers("Color").single())
        assertEquals("center", EnglishContractions.offers("centre").single())
        assertTrue(EnglishContractions.offers("coLor").isEmpty())
        assertEquals("Should've", EnglishContractions.offers("Shouldve").single())
        assertEquals("THEY'VE", EnglishContractions.offers("THEY’V").single())
        assertTrue(EnglishContractions.offers("they’ve").isEmpty())
        for (raw in listOf("","yourself","you ","home","@you","I'm","they're")) {
            assertTrue(raw,EnglishContractions.offers(raw).isEmpty())
        }
    }
}
