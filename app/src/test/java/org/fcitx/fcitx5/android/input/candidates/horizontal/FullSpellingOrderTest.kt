package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class FullSpellingOrderTest {
    private val entries = mapOf("yifu" to listOf("衣服"), "yige" to listOf("一哥", "一个"), "buluo" to listOf("部落", "不落"),
        "xuexiao" to listOf("学校"), "xiaoshuo" to listOf("小说"), "yilai" to listOf("以来"))

    private fun order(code: String, vararg words: String, exact: List<String> = emptyList(),
                      hidden: String = "") = FullSpellingOrder.apply(code, arrayOf(*words),
        IntArray(words.size) { it + 10 }, exact, { entries[it].orEmpty() }, { it == hidden })

    @Test fun completeReadingsKeepNativeTicketsAfterPrefixRestoration() {
        for ((code, word) in listOf("woqu" to "我去", "nibiye" to "你毕业", "yuegudu" to "越孤独",
                "baicubao" to "白醋包", "nikaixinma" to "你开心吗")) {
            val prefix = word.dropLast(1)
            val (words, ids) = order(code, prefix, word, exact = listOf(word))
            assertEquals(code, listOf(word, prefix), words.toList())
            assertEquals(code, listOf(11, 10), ids.toList())
            assertEquals(prefix, order(code, prefix, word, exact = listOf(word), hidden = word).first.first())
        }
        assertEquals("我", order("woqu", "我", "我去", exact = listOf("我去", "我取")).first.first())
        assertEquals("我取", order("woqu", "我取", "我去", exact = listOf("我去")).first.first())
    }

    @Test fun longerCounterAndFullPhraseBeatCompetingPrefixes() {
        assertEquals("一件衣服", order("yijianyifu", "意见衣服", "一件衣服").first.first())
        val (words, ids) = order("tushuguan", "图书", "图书馆", exact = listOf("图书馆"))
        assertEquals(listOf("图书馆", "图书"), words.toList())
        assertEquals(listOf(11, 10), ids.toList())
    }

    @Test fun doublePinyinKeepsNativeIdsAndTheMicrosoftFinal() {
        for (code in listOf("nihc", "nihk", "m;")) {
            assertEquals(code, DoublePinyinStrip.remaining("中国 " + code.uppercase()))
        }
        val (words, ids) = DoublePinyinStrip.nativeChoices(arrayOf("行", "中国", "中国", "重"),
            intArrayOf(7, 12, 20, 31), "行")
        assertEquals(listOf("中国", "重"), words.toList())
        assertEquals(listOf(12, 31), ids.toList())
    }

    @Test fun nativeTicketsFollowTheWords() {
        val (words, ids) = order("yigebuluo", "一哥部落", "一哥不落", "一各部落", "以各部落", "一个部落", "一个")
        assertEquals(listOf("一个部落", "一个"), words.take(2))
        assertEquals(listOf(14, 15, 10, 11, 12, 13), ids.toList())
    }

    @Test fun stableHeadDoesNotLetBadAssembliesReturn() {
        val (words, ids) = order("yigebuluo", "一个部落", "一各部落", "以各部落", "一", "一个")
        assertEquals(listOf("一个部落", "一个", "一"), words.take(3))
        assertEquals(listOf(10, 14, 13), ids.take(3))
    }

    @Test fun usesOtherNounsAndMeasures() {
        assertEquals("一个学校", order("yigexuexiao", "一哥学校", "异格学校").first.first())
        assertEquals("一本小说", order("yibenxiaoshuo", "译本小说", "一本小说").first.first())
        assertEquals(listOf("两个部落", "两个不落"), order("lianggebuluo", "两个不落", "两格部落", "两个部落").first.take(2))
        assertEquals(listOf("一个部落", "一个不落"), order("yigebuluo", "一哥部落", "一哥不落", "一个不落").first.take(2))
        assertEquals("两个部落", order("lianggebuluo", "亮哥部落", "两个部落").first.first())
        assertEquals("沃集鲜", order("wojixian", "我极限", "沃集鲜", exact = listOf("沃集鲜")).first.first())
    }

    @Test fun respectsHiddenWordsAmbiguityAndIncompleteInput() {
        assertEquals("一哥部落", order("yigebuluo", "一哥部落", hidden = "一个部落").first.first())
        assertEquals("一直以来", order("yizhiyilai", "一直以来", "一只以来").first.first())
        assertEquals("一哥", order("yige", "一哥", "一个").first.first())
        assertEquals("一哥部落", order("yigebul", "一哥部落").first.first())
        assertEquals("一哥部落", order("yigebuluo", "一哥部落", "一个部落",
            exact = listOf("一哥部落")).first.first())
    }
}
