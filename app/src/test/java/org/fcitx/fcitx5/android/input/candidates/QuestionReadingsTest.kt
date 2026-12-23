// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.*
import org.junit.Test

class QuestionReadingsTest {
    private val rows = mapOf("yihan" to listOf("已含", "遗憾"), "shijian" to listOf("时间"),
        "wanyi" to listOf("网易", "万一", "婉仪", "玩意"), "wanyier" to listOf("玩意儿"),
        "yisi" to listOf("意思"), "dongxi" to listOf("东西"), "chenggong" to listOf("成功"),
        "aiqing" to listOf("爱情"), "beijing" to listOf("北京"))
    private val tags = mapOf("遗憾" to "a", "玩意" to "n", "玩意儿" to "n", "网易" to "n",
        "时间" to "n", "成功" to "a", "爱情" to "n", "意思" to "n", "东西" to "ns", "北京" to "ns")
    private val known = setOf("啥玩意", "啥意思", "啥东西", "这算", "这段", "那算", "这叫")
    private fun ask(code: String, correct: Boolean = true) = QuestionReadings.analyze(code, correct,
        { rows[it].orEmpty() }, known::contains, tags::get, { a,b -> a == 'd' && b == 's' })
    @Test fun completeAndMixed() {
        for (key in listOf("zhe", "zh", "z")) {
            assertEquals("这算遗憾吗", ask(key+"suanyihanma")?.word)
            assertEquals("这算成功吗", ask(key+"suanchenggongma")?.word)
        }
        assertEquals("那算爱情吗", ask("nasuanaiqingma")?.word)
        assertEquals("这叫爱情吗", ask("zhejiaoaiqingma")?.word)
    }
    @Test fun mixedPredicativeQuestionKeepsTheLiteralReading() {
        val result = requireNotNull(ask("zhduanyihanma"))
        assertEquals("这算遗憾吗", result.word)
        assertEquals("这段遗憾吗", result.alternative)
        assertEquals("这算成功吗", ask("zhduanchenggongma")?.word)
        assertEquals("这段遗憾吗", ask("zhduanyihanma", false)?.word)
        assertEquals("这段时间吗", ask("zhduanshijianma")?.word)
        assertNull(ask("zhduanyihanma", false)?.alternative)
        assertNull(ask("zheduanyihanma")?.alternative)
        assertNull(ask("zhduanshijianma")?.alternative)
        for (input in listOf("zhduan", "zheduan", "zhesuan", "zhesuanchengrenminbi",
                "mawanyiju", "mawanyijuhua", "wanyi", "mawan", "ma", "ma123", "mabeijing"))
            assertNull(input, ask(input))
    }
    @Test fun interrogativeAndNounBoundary() {
        assertEquals("嘛玩意", ask("mawanyi")?.word)
        assertEquals("嘛玩意儿", ask("mawanyier")?.word)
        assertEquals("啥玩意", ask("shawanyi")?.word)
        assertEquals("嘛意思", ask("mayisi")?.word)
        assertEquals("什么东西", ask("shenmedongxi")?.word)
        assertEquals("这啥玩意", ask("zheshawanyi")?.word)
        assertNull(ask("mawany"))
        assertNull(QuestionReadings.analyze("mawanyi", true, { listOf("玩意", "意思") },
            known::contains, tags::get, { _,_ -> true }))
    }
    @Test fun nativeTicketsAndBackupsStayAligned() {
        val result = requireNotNull(ask("zhduanyihanma"))
        val input = listOf("诊断遗憾吗", "这", "这段遗憾吗", "这段", "这段遗憾吗", "诊断仪悍马")
        assertEquals(listOf(-1, 2, 1, 3, 0, 5), result.order(input, result::weak))
        val (words, ids) = result.rank(input.toTypedArray(), IntArray(input.size) { it + 10 }, -400, result::weak)
        assertEquals(listOf("这算遗憾吗", "这段遗憾吗"), words.take(2))
        assertEquals(listOf(-400, 12), ids.take(2))
        val slang = requireNotNull(ask("mawanyi"))
        assertEquals(listOf(-1, 1, 3, 0, 2),
            slang.order(listOf("骂完一", "嘛", "妈湾一", "骂完"), slang::weak))
    }

    @Test fun mixedOnsetNeedsUnambiguousFullPredicate() {
        val dictionary = mapOf("chizaofan" to listOf("吃早饭"), "shuoyingyu" to listOf("说英语"),
            "zhidao" to listOf("知道", "指导"), "chufa" to listOf("出发"), "chifa" to listOf("吃法"))
        fun query(code: String) = QuestionReadings.analyze(code, false, { dictionary[it].orEmpty() },
            { false }, { null }, { _, _ -> false })?.word
        assertEquals("吃早饭了吗", query("chzaofanlema"))
        assertEquals("说英语吗", query("shyingyuma"))
        assertEquals("知道吗", query("zhdaoma"))
        for (key in listOf("ch", "sh", "zh", "chfama", "chifanma", "shanghaima", "zhongguoma"))
            assertNull(key, query(key))
    }

    @Test fun particleAndDialectFrames() {
        val evidence = known + listOf("弄啥", "干嘛呢", "什么情况")
        fun query(code: String) = QuestionReadings.analyze(code, false, {
            if (it == "qingkuang") listOf("情况") else rows[it].orEmpty()
        }, evidence::contains, { if (it == "情况") "n" else tags[it] }, { _, _ -> false })?.word
        for ((code, word) in mapOf("ganmane" to "干嘛呢", "nongmane" to "弄嘛呢",
            "shaqingkuang" to "啥情况", "shadongxi" to "啥东西", "shayisi" to "啥意思",
            "shenma" to null, "shenme" to null, "shenme" + "wanyier" to "什么玩意儿",
            "shenme" + "wanyi" to "什么玩意", "nashishawanyi" to "那是啥玩意"))
            assertEquals(code, word, query(code))
    }

    @Test fun editAndConversionBoundaries() {
        assertEquals("嘛玩意儿", ask("mawanyie")?.word)
        assertEquals("这段遗憾", ask("zhduanyihan")?.word)
        assertNull(ask("zhduanyihan")?.alternative)
        val table = mapOf("zhesuan" to listOf("这算", "折算"), "renminbi" to listOf("人民币"),
            "meiyuan" to listOf("美元"), "guo" to listOf("国"))
        fun convert(code: String) = QuestionReadings.conversion(code, { table[it].orEmpty() },
            mapOf("折算" to "v", "人民币" to "n", "美元" to "q")::get)?.word
        assertEquals("折算成人民币", convert("zhesuanchengrenminbi"))
        assertEquals("折算成美元", convert("zhesuanchengmeiyuan"))
        assertNull(convert("zhesuanchenggongma"))
        assertNull(convert("zhesuanchengguo"))
    }

    @Test fun learnedWinnerStillCleansUpBackups() {
        val result = requireNotNull(ask("mawanyi"))
        assertTrue(result.canOrder("嘛玩意", true, "嘛玩意", emptyList()))
        assertFalse(result.canOrder("骂完一", true, null, emptyList()))
        assertFalse(result.canOrder("马湾一", false, "马湾一", emptyList()))
        assertFalse(result.canOrder("另一个", false, null, listOf("另一个")))
        assertEquals(listOf(0, 3, 4, 1, 2), result.order(
            listOf("嘛玩意", "骂完一", "妈湾一", "嘛", "骂完"), result::weak))
    }

    @Test fun completedMeasureKeepsLiteralVerb() {
        fun query(key: String, first: String) = QuestionReadings.completedMeasure(key, first) {
            if (it == "yijuhua") listOf("一句话") else emptyList()
        }
        val result = requireNotNull(query("mawanyijuhua", "骂完一句话"))
        assertTrue(result.weak("妈湾一句话"))
        assertFalse(result.weak("骂完一句话"))
        assertFalse(result.weak("骂完"))
        assertNull(query("mawanyi", "骂完一"))
        assertNull(query("mawanyijuhua", "马湾一句话"))
        assertTrue(requireNotNull(ask("shenmewanyi")).weak("什么万亿"))
    }

    @Test fun selectiveDemotion() {
        val result = requireNotNull(ask("mawanyi"))
        for (word in listOf("骂完一","妈湾一","吗玩意","马湾一")) assertTrue(word,result.weak(word))
        for (word in listOf("嘛玩意","马湾","骂完","嘛","骂完一句话")) assertFalse(word,result.weak(word))
        val sentence = requireNotNull(ask("zhesuanyihanma"))
        for (word in listOf("折算遗憾吗","者算以汉马","这双遗憾吗")) assertTrue(word,sentence.weak(word))
        for (word in listOf("这算","折算","这","这算遗憾吗")) assertFalse(word,sentence.weak(word))
    }
}
