// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExactPairPreviewTest {
    @Test fun oneIdenticalAliasConfirmsOnlyTheExactReading() {
        val index = MixedReadingIndex(sequenceOf(
            "乐队\tyue'dui\t\tcommon-readings\t142",
            "清风\tqing'feng\t\tcommon-readings\t99"))
        val alias = listOf("乐队")
        assertEquals(index.preview("yuedui"), index.preview("yuedui", alias))
        assertEquals(alias, index.preview("yuedui", alias))
        for (code in listOf("ledui", "yuedu", "yueduii", "ydui", "yuedv")) {
            assertTrue(code, index.preview(code, alias).isEmpty())
        }
        assertTrue(index.preview("yuedui", listOf("乐团")).isEmpty())
        assertTrue(index.preview("yuedui", listOf("乐队", "乐团")).isEmpty())
        assertTrue(index.preview("qingfeng", listOf("清风")).isEmpty())
    }

    @Test fun dailyTokenInEitherPositionAppliesOnlyToAnExactScoredPair() {
        val index = MixedReadingIndex(sequenceOf(
            "琴声\tqin'sheng\t\tdaily-vocabulary,music-vocabulary\t100",
            "山林\tshan'lin\t\tmusic-vocabulary,daily-vocabulary\t128",
            "湖光\thu'guang\t\tmusic-vocabulary\t200",
            "竹林\tzhu'lin\t\tnon-daily-vocabulary,music-vocabulary\t140",
            "笛声\tdi'sheng\t\tdaily-vocabulary,music-vocabulary\t99"))
        assertEquals(listOf("琴声"), index.preview("qinsheng"))
        assertEquals(listOf("山林"), index.preview("shanlin"))
        assertTrue(index.preview("qinsheng", listOf("亲生")).isEmpty())
        assertNull(index.provisional("qinsheng"))
        for (code in listOf("qsheng", "qinshen", "huguang", "zhulin", "disheng")) {
            assertTrue(code, index.preview(code).isEmpty())
        }
    }

    @Test fun existingLeaderAndAmbiguityGuardsSurviveAdditionalEvidence() {
        val index = MixedReadingIndex(sequenceOf(
            "新生\txin'sheng\t\tcommon-readings\t136",
            "心声\txin'sheng\t\tdaily-vocabulary,music-vocabulary\t221",
            "江风\tjiang'feng\t\tcommon-readings\t160",
            "江枫\tjiang'feng\t\tcommon-readings\t70",
            "西昂\txi'ang\t\tcommon-readings\t180",
            "香气\txiang'qi\t\tcommon-readings\t120"))
        assertEquals(listOf("新生"), index.preview("xinsheng"))
        assertTrue(index.preview("xinsheng", listOf("心声")).isEmpty())
        assertTrue(index.preview("jiangfeng", listOf("江风")).isEmpty())
        assertTrue(index.preview("xiang", listOf("西昂")).isEmpty())
    }

    @Test fun fourLetterDailyPairRequiresTwoUnambiguousSyllables() {
        val day = "我去\two'qu\t日常交流\tdaily-vocabulary\t4"
        val index = MixedReadingIndex(sequenceOf(day))
        assertEquals(listOf("我去"), index.preview("woqu"))
        assertTrue(index.preview("woqu", listOf("我取")).isEmpty())
        assertTrue(MixedReadingIndex(sequenceOf(day, "我取\two'qu")).preview("woqu").isEmpty())
        assertTrue(MixedReadingIndex(sequenceOf(day.dropLast(1) + "1")).preview("woqu").isEmpty())
        assertTrue(MixedReadingIndex(sequenceOf("下雨\txia'y\t天气\tdaily-vocabulary\t4")).preview("xiay").isEmpty())
    }
}
