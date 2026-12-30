// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

import org.junit.Assert.*
import org.junit.Test

class MixedReadingIndexTest {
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
