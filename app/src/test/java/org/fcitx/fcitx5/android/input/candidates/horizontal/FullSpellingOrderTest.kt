package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.junit.Assert.*
import org.junit.Test

class FullSpellingOrderTest {
    @Test fun eachPublicationRestoresFullSpellingAndPreservesLiveSelectionTickets() {
        for (code in listOf("hewei", "he wei", "he'wei")) {
            val row = StripEntries(arrayOf("何", "和", "何为", "合围"), intArrayOf(0, 6, 11, 17))
            FullSpellingOrder.restoreWholeHead(code, row, listOf("合围"), listOf("何为"), "和",
                { false }, { null })
            assertEquals(listOf("何为", "和", "何", "合围"), row.words.toList())
            assertEquals(listOf(11, 6, 0, 17), row.ids.toList())
        }
        val late = StripEntries(arrayOf("也", "夜生活"), intArrayOf(2, 27))
        FullSpellingOrder.restoreWholeHead("yeshenghuo", late, emptyList(), emptyList(), null,
            { false }, { "yeshenghuo" })
        assertEquals(listOf(27, 2), late.ids.toList())
    }

    @Test fun noPromotionOverPinnedOrLiteralSinglesOrForAnIncompleteSpelling() {
        for ((code, first, other) in listOf(Triple("xian", "先", "西安"),
            Triple("woqu", "我", "我去"), Triple("hewe", "何", "何为"))) {
            val row = StripEntries(arrayOf(first, other), intArrayOf(7, 8))
            FullSpellingOrder.restoreWholeHead(code, row, if (code == "xian") listOf(first, other) else emptyList(),
                emptyList(), null, { it == "我" }, { if (it == "何为") "hewei" else code })
            assertEquals(listOf(7, 8), row.ids.toList())
        }
    }

    @Test fun prefixExtensionCannotLeapfrogAnEarlierCompleteHomophone() {
        // A segmented reading can coexist with a shorter whole-run homophone.
        val words = arrayOf("西安", "先行", "西安行")
        val page = FullSpellingOrder.finish("xianxing", words, intArrayOf(3, 4, 7),
            emptyList(), listOf("先行", "西安行"), { _, _ -> false }, { "xian" })
        assertSame(words, page.words)
        assertArrayEquals(intArrayOf(3, 4, 7), page.ids)
    }

    @Test fun packedCompleteReadingOutranksItsNativePrefixWithoutInventingATicket() {
        for ((code, prefixCode, target) in listOf(
            Triple("yiqishenghuo", "yiqi", "一起生活"), Triple("tushuguan", "tushu", "图书馆"),
            Triple("baicubao", "baicu", "白醋包"), Triple("nizaihangzhouma", "nizai", "你在杭州吗")
        )) {
            val words = arrayOf(target.take(2), "其它", target)
            val ids = intArrayOf(42, 21, -115023)
            fun rank(reading: String?, pin: String = "") = FullSpellingOrder.finish(
                code, words, ids, emptyList(), listOf(target), { w, _ -> w == pin }, { reading })
            val result = rank(prefixCode)
            assertEquals(target, result.words.first())
            assertArrayEquals(intArrayOf(-115023, 42, 21), result.ids)
            for (pin in words) assertSame(words, rank(prefixCode, pin).words)
            for (reading in listOf(code, null)) assertSame(words, rank(reading).words)
            ids[0] = LEARNED_INDEX_BASE
            assertSame(words, rank(prefixCode).words)
        }
    }

    @Test fun exactPairsRetainTheirTicketsAheadOfFuzzyHeads() {
        val words = arrayOf("心曲", "星期五", "兴趣", "性趣", "星区")
        val ids = intArrayOf(-115002, 3, 17, -115020, 8)
        fun rank(reading: String?, pin: String = "") =
            FullSpellingOrder.finish("xingqu", words, ids, emptyList(), listOf("兴趣", "性趣"),
                { word, _ -> word == pin }, { reading })
        val page = rank("xinqu")
        assertArrayEquals(arrayOf("兴趣", "心曲", "星期五", "性趣", "星区"), page.words)
        assertArrayEquals(intArrayOf(17, -115002, 3, -115020, 8), page.ids)
        assertTrue(page.deferred.isEmpty())
        for (pin in words.take(3)) assertSame(words, rank("xinqu", pin).words)
        for (reading in listOf("xingqu", null, "xing")) assertSame(words, rank(reading).words)
        ids[0] = LEARNED_INDEX_BASE
        assertSame(words, rank("xinqu").words)
    }

    @Test fun exactPairsAreNotSpecificToOneEndingOrOneLayoutTicket() {
        for ((code, word, competing) in listOf(
            Triple("shijian", "时间", "sijian"), Triple("yinyue", "音乐", "yingyue"),
            Triple("liangcha", "凉茶", "liancha")
        )) {
            val page = FullSpellingOrder.finish(code, arrayOf("其它", word), intArrayOf(24, -115021),
                emptyList(), listOf(word), { _, _ -> false }, { competing })
            assertEquals(word, page.words.first())
            assertEquals(-115021, page.ids.first())
        }
    }

    @Test fun doublePinyinSuppressesCommittedTextAfterNormalizationWithoutResurrectingVariants() {
        val (text, ids) = DoublePinyinStrip.nativeChoices(
            arrayOf("學", "学", "去", "去", "看"), intArrayOf(10, 20, -7, 5, 9000), "學"
        )
        assertEquals(listOf("去", "看"), text.toList())
        assertEquals(listOf(-7, 9000), ids.toList())
        val empty = DoublePinyinStrip.nativeChoices(arrayOf("去"), intArrayOf(9), "去")
        assertEquals(0, empty.first.size)
        assertEquals(0, empty.second.size)
    }
    private val entries = mapOf("yifu" to listOf("衣服"), "yige" to listOf("一哥", "一个"), "buluo" to listOf("部落", "不落"),
        "xuexiao" to listOf("学校"), "xiaoshuo" to listOf("小说"), "yilai" to listOf("以来"))

    private fun order(code: String, vararg words: String, exact: List<String> = emptyList(),
                      hidden: String = "") = FullSpellingOrder.apply(code, arrayOf(*words),
        IntArray(words.size) { it + 10 }, exact, { entries[it].orEmpty() }, { it == hidden })

    @Test fun oneLearnedMisSplitCannotDisplaceAnInputMethodPhrase() {
        for ((code, prefix) in mapOf("benshurufa" to "本", "gaishurufa" to "该", "zhekuanshurufa" to "这款")) {
            val words = arrayOf(prefix + "书如法", prefix + "输入法", prefix + "属如法", prefix, prefix + "输入")
            val tickets = intArrayOf(-52, 17, 9, 5, 98)
            val row = FullSpellingOrder.nounPhrase(code, words, tickets, { emptyList() }, { false }) { false }
            assertEquals(listOf(words[1], words[3], words[4]), row.first.toList())
            assertArrayEquals(intArrayOf(17, 5, 98), row.second)
            assertSame(words, FullSpellingOrder.nounPhrase(code, words, tickets, { emptyList() }, { false }) { it == 0 }.first)
            assertSame(words, FullSpellingOrder.nounPhrase(code.dropLast(1), words, tickets, { emptyList() }, { false }) { false }.first)
            words[1] = prefix + "书"
            assertSame(words, FullSpellingOrder.nounPhrase(code, words, tickets, { emptyList() }, { false }) { false }.first)
        }
    }

    @Test fun traditionalDeterminersMatchTheLiveTicketWithoutRewritingIt() {
        for ((reading, prefix) in mapOf("ben" to "本", "gai" to "該", "zhege" to "這個",
            "nage" to "那個", "zhekuan" to "這款", "nakuan" to "那款", "yikuan" to "一款",
            "yige" to "一個", "zhezhong" to "這種", "nazhong" to "那種")) {
            val code = "$reading'shu ru fa"
            assertTrue(FullSpellingOrder.hasDeterminer(code))
            val words = arrayOf(prefix + "書如法", prefix + "輸入法", prefix + "屬如法", prefix, prefix + "輸入")
            val ids = intArrayOf(-52, 71, 14, 11, 9)
            fun order(protect: Int) = FullSpellingOrder.nounPhrase(code, words, ids, { emptyList() },
                { false }) { it == protect }
            val page = order(-1)
            assertEquals(listOf(words[1], words[3], words[4]), page.first.toList())
            assertArrayEquals(intArrayOf(71, 11, 9), page.second)
            assertArrayEquals(intArrayOf(71, 14, 11, 9), order(2).second)
            assertSame(words, order(0).first)
            words[1] = prefix + "輸"
            assertSame(words, order(-1).first)
        }
    }

    @Test fun traditionalNounRequiresARealTicketEvenWithAnExactReading() {
        val code = "gailiulanqi"
        val words = arrayOf("該流覽器", "該瀏覽器", "該", "改瀏覽器")
        val ids = intArrayOf(20, -115_001, 24, 9)
        fun order(entries: Map<String, List<String>>) = FullSpellingOrder.nounPhrase(code, words, ids,
            { entries[it].orEmpty() }, { false }) { false }
        val whole = mapOf(code to listOf("该浏览器"))
        assertSame(words, order(emptyMap()).first)
        assertEquals(listOf("該瀏覽器", "該", "改瀏覽器"), order(whole).first.toList())
        assertArrayEquals(intArrayOf(-115_001, 24, 9),
            order(mapOf("liulanqi" to listOf("浏览器", "瀏覽器"))).second)
        assertSame(words, order(mapOf(code to listOf("该浏览器", "该流览器"))).first)
        words[1] = "該瀏覽"
        assertSame(words, order(whole).first)
    }

    @Test fun nounPhrasesRetainAttestedAlternativesAndOriginalTickets() {
        val row = FullSpellingOrder.nounPhrase("gaishurufa",
            arrayOf("概述如法", "该输入法", "改输入法", "改属如法", "该书如法", "该"),
            intArrayOf(4, 1, 5, 2, 3, 9), { emptyList() }, { it == "改属如法" }) { it == 4 }
        assertArrayEquals(intArrayOf(1, 5, 2, 3, 9), row.second)
        val words = arrayOf("本流览器", "本浏览器", "本")
        val ids = intArrayOf(1, 2, 3)
        fun ordered(nouns: List<String>) = FullSpellingOrder.nounPhrase("benliulanqi", words, ids,
            { if (it == "liulanqi") nouns else emptyList() }, { false }) { false }
        assertSame(words, ordered(emptyList()).first)
        assertArrayEquals(intArrayOf(2, 3), ordered(listOf("浏览器")).second)
    }

    @Test fun literalNounWinsOverLongerContextAndUnrelatedGuesses() {
        val nouns = mapOf("wenjianjia" to listOf("文件夹"), "jisuanqi" to listOf("计算器"))
        fun row(code: String, vararg words: String) = FullSpellingOrder.nounPhrase(code, arrayOf(*words),
            IntArray(words.size) { it + 7 }, { nouns[it].orEmpty() }, { false }) { false }
        val folder = row("gaiwenjianjia", "打开文件夹", "该文件夹", "该文减价", "该", "该文件")
        assertArrayEquals(intArrayOf(8, 10, 11), folder.second)
        val calculator = row("benjisuanqi", "本计算器", "人际关系", "本季算起", "本机", "本")
        assertEquals(listOf("本计算器", "本机", "本"), calculator.first.toList())
    }

    @Test fun verifiedQuestionsRetainPrefixesAndProtectedChoicesWithOriginalTickets() {
        val words = arrayOf("你在杭州吗", "你在", "你", "你戴", "拟在", "利在", "你在杭州", "妮", "🙂")
        val ids = IntArray(words.size) { 20 + it }
        val (row, tickets) = FullSpellingOrder.questionBackups("nizaihangzhouma", words, ids) { it == 7 }
        assertEquals(listOf("你在杭州吗", "你在", "你", "你在杭州", "妮", "🙂"), row.toList())
        assertEquals(listOf(20, 21, 22, 26, 27, 28), tickets.toList())
        for (code in listOf("nizaihangzhoum", "wozaihangzhouma", "nizai")) {
            assertSame(words, FullSpellingOrder.questionBackups(code, words, ids) { false }.first)
        }
    }

    @Test fun questionFrameKeepsTheObjectAndRestoresACompleteReading() {
        val words = arrayOf("尼著在武汉马", "你住在武汉吗", "你住在武汉马", "你住在", "你", "你住在武汉")
        val ids = intArrayOf(13, 42, 27, 21, 99, 28)
        val code = "nizhuzaiwuhanma"
        val (row, tickets) = FullSpellingOrder.questionBackups(code, words, ids) { false }
        assertEquals(listOf("你住在武汉吗", "你住在", "你", "你住在武汉"), row.toList())
        assertEquals(listOf(42, 21, 99, 28), tickets.toList())
        assertSame(words, FullSpellingOrder.questionBackups(code, words, ids) { it == 0 }.first)
        val other = arrayOf("你住在上海吗", "你住在武汉吗")
        assertSame(other, FullSpellingOrder.questionBackups(code, other, intArrayOf(1,2)) { false }.first)
    }

    @Test fun matchAfterTheNativeWindowReturnsWithItsOwnTicket() {
        for ((code, target) in listOf("hewei" to "何为", "nijia" to "你家", "zhetiao" to "这条",
            "yiqishenghuo" to "一起生活", "sunyanzi" to "孙燕姿",
            "lianxiangyingyongshangdian" to "联想应用商店", "aaa" to "啊啊啊")) {
            val words = Array(27) { if (it == 26) target else "好" }
            val tickets = IntArray(words.size) { if (it == 26) -115021 else it + 3 }
            val result = FullSpellingOrder.finalReading(code, words, tickets, listOf(target),
                { error("Indexed reading did not need a reverse lookup") }) { false }
            assertEquals(code, target, result.first.first())
            assertEquals(-115021, result.second.first())
            assertEquals(tickets.toList(), result.second.drop(1) + result.second.first())
            assertEquals("好", words.first())
            assertSame(words, FullSpellingOrder.finalReading(code, words, tickets,
                listOf(target), { null }) { it == 0 }.first)
        }
    }

    @Test fun nativeShortPairsAndTiedReadingsRemainSelectable() {
        val words = arrayOf("和", "河", "何为", "何谓")
        val ids = intArrayOf(0, 4, 12, 15)
        val result = FullSpellingOrder.finalReading("hewei", words, ids, emptyList(),
            { if (it == "何为") "hewei" else null }) { false }
        assertEquals(listOf(12, 0, 4, 15), result.second.toList())
        val alternatives = FullSpellingOrder.preferWordBackups(result.first, result.second,
            listOf("何为", "何谓")) { false }
        assertEquals(listOf("何为", "何谓", "和", "河"), alternatives.first.toList())
        assertEquals(listOf(12, 15, 0, 4), alternatives.second.toList())
        assertSame(words, FullSpellingOrder.finalReading("hewe", words, ids, emptyList(),
            { "hewei" }) { false }.first)
    }

    @Test fun multiSyllableBackupsReuseNativeStemsWithoutRemovingOffscreenSingles() {
        val words = arrayOf("手势舞", "收", "首", "手", "手势", "受")
        val ids = intArrayOf(-115000, 0, 3, 5, 8, 13)
        val known = listOf("手势舞")
        val (page, tickets) = FullSpellingOrder.preferWordBackups(words, ids, known) { false }
        assertEquals(listOf(-115000, 8, 0, 3, 5, 13), tickets.toList())
        val keep = org.fcitx.fcitx5.android.input.candidates.BackupPriority.compoundSlots(
            "shoushiwu", page, known, { it == 2 }, { null }, { false })
        assertEquals(listOf(0, 1, 2, 4), keep)
        assertEquals("首", page[3])
        assertEquals(3, tickets[3])
        val short = arrayOf("一个部落", "一", "以", "一个部")
        assertSame(short, FullSpellingOrder.preferWordBackups(short, intArrayOf(0, 2, 5, 8),
            listOf(short[0])) { false }.first)
    }

    @Test fun singleHomophonesCannotDisplaceCompleteNativeSentences() {
        val code = "nizaihangzhouma"
        val target = "你在杭州吗"
        fun run(known: Boolean, pin: Boolean, spelling: String) = FullSpellingOrder.finalReading(
            code, arrayOf("里", "你在", target), intArrayOf(8, 11, 18),
            if (known) listOf(target) else emptyList(), { spelling }, { it == 0 && pin })
        for (known in listOf(false, true)) {
            val (words, ids) = run(known, false, code)
            assertEquals(listOf(target, "里", "你在"), words.toList())
            assertEquals(listOf(18, 8, 11), ids.toList())
            assertEquals("里", run(known, true, code).first.first())
        }
        assertEquals("里", run(false, false, "nizaihangzhou").first.first())
    }

    @Test fun anAutomaticSubjectSubstitutionCannotOverrideTheTypedPronoun() {
        val words = arrayOf("我在上班吗", "你在上班吗", "你在")
        val fixed = FullSpellingOrder.finalReading("nizaishangbanma", words, intArrayOf(3, 7, 9),
            listOf(words[1]), { null }, { false })
        assertEquals(listOf("你在上班吗", "你在"), fixed.first.toList())
        assertEquals(listOf(7, 9), fixed.second.toList())
    }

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
