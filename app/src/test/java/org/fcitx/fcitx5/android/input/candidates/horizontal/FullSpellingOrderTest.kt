package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class FullSpellingOrderTest {
    private val entries = mapOf("yige" to listOf("一哥", "一个"), "buluo" to listOf("部落", "不落"),
        "xuexiao" to listOf("学校"), "xiaoshuo" to listOf("小说"), "yilai" to listOf("以来"))

    private fun order(code: String, vararg words: String, exact: List<String> = emptyList(),
                      hidden: String = "") = FullSpellingOrder.apply(code, arrayOf(*words),
        IntArray(words.size) { it + 10 }, exact, { entries[it].orEmpty() }, { it == hidden })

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
