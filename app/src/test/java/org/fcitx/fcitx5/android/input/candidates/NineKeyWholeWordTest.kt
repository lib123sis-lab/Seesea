// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.*
import org.junit.Test

class NineKeyWholeWordTest {
    @Test fun learningCannotLockAPrefixAsTheCompletePhrase() {
        assertTrue(NineKeyWholeWord.prefixOnly("我", listOf("我去", "卧铺")))
        assertFalse(NineKeyWholeWord.prefixOnly("先", listOf("先", "西安")))
        assertFalse(NineKeyWholeWord.prefixOnly("我去", listOf("我去", "我去上班")))
        assertFalse(NineKeyWholeWord.prefixOnly("我", listOf("卧铺")))
    }

    @Test fun exactPeersRequireContextAndMatchingCommitSpans() {
        val row = listOf("我去", "卧铺", "我取", "夜曲")
        val readings = listOf("wo'qu", "wo'pu", "wo'qu", "ye'qu")
        fun peer(previous: String?, visible: List<String> = row, partial: String = "", digits: String = "9678") =
            NineKeyWholeWord.contextualPeer(digits, previous, visible, row, readings) { it == partial }
        assertEquals("卧铺" to "wo pu", peer("火车"))
        assertEquals("卧铺" to "wo pu", peer("硬座换"))
        assertNull(peer("肖邦")) // ye qu is 9378, not 9678
        assertNull(peer(null))
        assertNull(peer("今天"))
        assertNull(peer("火车", row - "卧铺"))
        assertNull(peer("火车", partial = "卧铺"))
        assertNull(peer("火车", partial = "我去"))
        assertNull(peer("火车", digits = "967"))
    }

    @Test fun exactPeersKeepTheirTicketAndNeverReviveAFilteredWord() {
        val row = listOf("我去", "我", "心曲", "卧铺", "我取", "窝铺")
        val bucket = listOf("我去", "卧铺", "我取", "窝铺", "已隐")
        assertEquals(listOf("我去", "卧铺", "我取", "我", "心曲", "窝铺"),
            NineKeyWholeWord.keepPeers(row, bucket) { false })
        assertEquals(listOf("我去", "我取", "窝铺", "我", "心曲", "卧铺"),
            NineKeyWholeWord.keepPeers(row, bucket) { it == "卧铺" })
        assertEquals(row, NineKeyWholeWord.keepPeers(row, listOf("我取", "卧铺")) { false })
    }

    @Test fun confirmedInitialsReserveTheSecondSlotUntilSelected() {
        val raw = listOf("也可以", "再联系", "沃集鲜")
        val reserved = NineKeyWholeWord.reserveInitials(raw, "中科院", false)
        assertEquals(listOf("也可以", "中科院", "再联系", "沃集鲜"), reserved)
        assertSame(reserved, NineKeyWholeWord.reserveInitials(reserved, "中科院", false))
        assertEquals(listOf("中科院") + raw, NineKeyWholeWord.reserveInitials(reserved, "中科院", true))
    }

    @Test fun exactWholeWordBeatsHomophonesAndPartialChips() {
        val raw = listOf("煤油", "美油", "美优", "没有", "内有")
        val ranked = NineKeyWholeWord.promote(raw, listOf("没有"))
        assertEquals(listOf("没有", "煤油", "美油", "美优", "内有"), ranked)
        assertEquals(listOf("没有", "没", "有", "煤油", "美油", "美优", "内有"),
            NineKeyWholeWord.merge(ranked.first(), listOf("没", "有"), ranked))
    }

    @Test fun rankPreservesExistingTieBreaksAndFilteredWords() {
        val raw = listOf("内有", "没油", "没有")
        assertEquals("没油", NineKeyWholeWord.promote(raw, listOf("没有", "没油")).first())
        assertSame(raw, NineKeyWholeWord.promote(raw, listOf("美优")))
        assertEquals(listOf("内有", "煤油", "没油", "没有"),
            NineKeyWholeWord.merge("内有", listOf("煤油", "没油"), raw))
        assertEquals(listOf("煤油", "内有", "没油", "没有"),
            NineKeyWholeWord.merge("美优", listOf("煤油"), raw))
    }

    @Test fun explicitlyChosenReadingWinsOverCanonicalPolyphone() {
        val bucket = listOf("朝阳" to "chao'yang", "朝阳" to "zhao'yang", "招养" to "zhao'yang")
        assertEquals(mapOf("朝阳" to "chao'yang"),
            NineKeyWholeWord.matchingReadings(bucket, listOf("chao", "yang"), "cy"))
        assertEquals(2, NineKeyWholeWord.matchingReadings(bucket, null, "zy").size)
        assertTrue(NineKeyWholeWord.matchingReadings(bucket, listOf("zhao", "yan"), "zy").isEmpty())
    }

    @Test fun preservesSyllableBoundariesOnExplicitChoice() {
        val bucket = listOf("西安" to "xi'an", "先" to "xian")
        assertEquals(mapOf("西安" to "xi'an"),
            NineKeyWholeWord.matchingReadings(bucket, listOf("xi", "an"), "xian"))
        assertEquals(mapOf("先" to "xian"),
            NineKeyWholeWord.matchingReadings(bucket, listOf("xian"), "xian"))
    }
}
