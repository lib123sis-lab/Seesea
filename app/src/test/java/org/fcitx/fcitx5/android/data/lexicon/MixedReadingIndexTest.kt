// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

import org.junit.Assert.*
import org.junit.Test

class MixedReadingIndexTest {
    @Test fun previewUsesOnlyAttestedWholeReadingsWithAStableLeader() {
        val index = MixedReadingIndex(sequenceOf(
            "何谓\the'wei\t日常词语\tverified-vocabulary\t110",
            "何为\the'wei\t日常词语\tverified-vocabulary\t122",
            "合围\the'wei\t\tcommon-readings\t1",
            "时间\tshi'jian\t\tcommon-readings,music-vocabulary\t240",
            "实践\tshi'jian\t\tcommon-readings\t199",
            "事件\tshi'jian\t\tcommon-readings\t206",
            "世间\tshi'jian\t\tcommon-readings\t150",
            "音乐\tyin'yue\t\tcommon-readings\t202",
            "饮月\tyin'yue\t\tmusic-vocabulary\t300",
            "西安\txi'an\t地名\tverified-vocabulary\t260",
            "资历\tzi'li\t\tcommon-readings\t115",
            "自立\tzi'li\t\tcommon-readings\t115",
            "意向\tyi'xiang\t\tcommon-readings\t150",
            "一项\tyi'xiang\t\tcommon-readings\t150"))
        assertNull(index.provisional("hewei"))
        assertEquals(listOf("何为", "何谓"), index.preview("hewei"))
        assertEquals(listOf("时间", "事件", "实践"), index.preview("shijian"))
        assertEquals(listOf("音乐"), index.preview("yinyue"))
        for (key in listOf("xian", "zili", "yixiang", "hewe", "heweii", "hwei", "HEWEI"))
            assertTrue(key, index.preview(key).isEmpty())
        assertTrue(index.preview("hewei", listOf("其他")).isEmpty())
    }

    @Test fun competingInitialsRequireMatchingCompleteVerifiedReadingsInAbbreviationOrder() {
        val index = MixedReadingIndex(sequenceOf(
            "蚌埠住了\tbeng'bu'zhu'le\t简拼\tverified-vocabulary\t1",
            "绷不住了\tbeng'bu'zhu'le\t简拼\tverified-vocabulary\t1",
            "不变质量\tbu'bian'zhi'liang\t\tcommon-readings\t0"))
        val order = listOf("绷不住了", "蚌埠住了")
        assertEquals(order, index.preview("bbzl", order))
        assertTrue(index.preview("bbzl", listOf("不变质量", "绷不住了")).isEmpty())
        assertTrue(index.preview("bbzl", listOf("绷不住了", "其他")).isEmpty())
        assertTrue(index.preview("bbzl").isEmpty())
        assertTrue(index.preview("bbz", order).isEmpty())
        assertTrue(index.preview("benbzl", order).isEmpty())
    }

    @Test fun quickReadingsPreserveConflictsAndSpelling() {
        val words = MixedReadingIndex(sequenceOf(
            "杏仁茶\txing'ren'cha\t饮料\tdaily-vocabulary\t4",
            "栩栩如生\txu'xu'ru'sheng\t成语\tverified-vocabulary\t120",
            "津津有味\tjin'jin'you'wei\t成语\tverified-vocabulary\t100",
            "经济业务\tjing'ji'ye'wu\t通用\tcommon-readings\t3",
            "冷冷清清\tleng'leng'qing'qing\t成语\tverified-vocabulary\t128",
            "我以为\two'yi'wei\t日常\tverified-vocabulary\t1",
            "许愿星\txu'yuan'xing\t日常\tverified-vocabulary\t1",
            "积少成多\tji'shao'cheng'duo\t成语\tverified-vocabulary\t200"))
        assertEquals("许愿星",words.provisional("xvyuanxing"))
        assertEquals("我以为",words.provisional("wyiwei"))
        assertEquals("冷冷清清",words.provisional("llqq"))
        assertEquals("积少成多",words.provisional("jscd"))
        for (code in listOf("xrc","jjyw","xyuan","xvyuaxing","wyiw","jsc","ji","jshcd")) {
            assertNull(code, words.provisional(code))
        }
    }

    @Test fun onlyScoredUnambiguousCompleteShortWordsAreProvisional() {
        val words = MixedReadingIndex(sequenceOf(
            "你家\tni'jia\t日常词语\tverified-vocabulary\t153",
            "何为\the'wei\t日常词语\tverified-vocabulary\t122",
            "何谓\the'wei\t日常词语\tverified-vocabulary\t110",
            "西安\txi'an\t地点\tverified-vocabulary\t520",
            "落缨\tluo'ying\t文学\tverified-vocabulary\t1"))
        assertEquals("你家", words.provisional("nijia"))
        for (code in listOf("nj", "nij", "xian", "hewei", "luoying")) {
            assertNull(code, words.provisional(code))
        }
    }

    @Test fun previewRequiresAnUnambiguousWholeReading() {
        val words = MixedReadingIndex(sequenceOf(
            "好天气\thao'tian'qi", "好天气\thao'tian'qi", "天气\ttian'qi",
            "理发店\tli'fa'dian", "理髮店\tli'fa'dian", "图书馆\ttu'shu'guan"))
        assertEquals("好天气", words.provisional("haotianqi"))
        assertEquals("图书馆", words.provisional("tushuguan"))
        for (code in listOf("", "h", "htq", "haotianq", "haotianqihao", "tianqi", "lifadian", "tushuguan1"))
            assertNull(code, words.provisional(code))
    }

    private val index = MixedReadingIndex(sequenceOf(
        "没关系\tmei'guan'xi", "没关系\tmei'guan'xi", "可以吗\tke'yi'ma",
        "早上好\tzao'shang'hao", "谢谢你\txie'xie'ni", "bad\tab'cd'ef"
    ))
    @Test fun mixedInitialsAndWholeSyllables() {
        for (code in listOf("mgx", "meigx","mguanxi","meiguanx","meiguanxi")) {
            assertEquals(code,listOf(MixedReadingIndex.Hit("没关系",false)),index.lookup(code,false))
        }
        assertEquals("早上好",index.lookup("zaosh",false).single().word)
        assertEquals("可以吗",index.lookup("kyima",false).single().word)
        assertTrue(index.lookup("mg",true).isEmpty())
        assertTrue(index.lookup("meiguan",true).isEmpty())
        assertTrue(index.lookup("m g x",true).isEmpty())
    }
    @Test fun correctionGate() {
        for (code in listOf("meiguanix","meiguannxi","meiguanxii")) {
            assertEquals(listOf(MixedReadingIndex.Hit("没关系",true)),index.lookup(code,true))
            assertTrue(index.lookup(code,false).isEmpty())
        }
        assertTrue(index.lookup("meiguanxyz",true).isEmpty())
    }

    @Test fun digraphsAndHomophonesPreserveEntryOrder() {
        val local = MixedReadingIndex(sequenceOf(
            "早上好\tzao'shang'hao", "指令\tzhi'ling", "智领\tzhi'ling", "指令\tzhi'ling",
            "长城汽车\tchang'cheng'qi'che", "长城\tchang'cheng", "银行\tyin'hang"
        ))
        for (code in listOf("chchqch", "changchqche", "chchengqc", "ccqc")) {
            assertEquals(code, "长城汽车", local.lookup(code, false).single().word)
        }
        assertEquals(listOf("指令", "智领"), local.lookup("zhiling", true).map { it.word })
        assertEquals("长城", local.lookup("chch", true).single().word)
        assertTrue(local.lookup("yinxing", true).isEmpty())
    }

    @Test fun interiorTyposRequireUniqueLongReadingsAndUnchangedEnds() {
        for (code in listOf("meiuanxi", "meigianxi")) {
            assertEquals(code, listOf(MixedReadingIndex.Hit("没关系", true)), index.lookup(code, true))
            assertTrue(index.lookup(code, false).isEmpty())
        }
        for (code in listOf("meiguan", "meiguaxiX", "meigtxi", "meiwuamxi", "meiguanxo", "meiguax", "keima")) {
            assertTrue(code, index.lookup(code, true).isEmpty())
        }
        val guarded = MixedReadingIndex(sequenceOf("没关系\tmei'guan'xi", "交换\tjiao'huan", "滚动\tgun'dong"))
        assertTrue(guarded.lookup("meigunxi", true).isEmpty())
        assertTrue(guarded.lookup("meihuanxi", true).isEmpty())
        val ambiguous = MixedReadingIndex(sequenceOf("没关系\tmei'guan'xi", "美观兮\tmei'guan'xi"))
        assertTrue(ambiguous.lookup("meiuanxi", true).isEmpty())
    }
}
