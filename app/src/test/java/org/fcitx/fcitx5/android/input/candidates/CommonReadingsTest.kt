// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.pinyin.SyllableCharIndex
import org.junit.Assert.*
import org.junit.Test

class CommonReadingsTest {
    @Test fun previewOfPriorityPhrasesRequiresOneReadingAndNoCompetingSpelling() {
        val words = listOf("我爱你\two ai ni", "没关系\tmei guan xi")
        val priorities = listOf("我爱你", "没关系")
        val table = CommonReadings.build(words.asSequence(), priorities)
        assertEquals("我爱你", table.previewCompressed("waini"))
        assertEquals("没关系", table.previewCompressed("mguanxi"))
        assertNull(table.previewCompressed("wain"))
        assertNull(table.previewCompressed("92464"))
        assertNull(CommonReadings.build(words.asSequence()).previewCompressed("waini"))
        for (alternative in listOf("外拟\twai ni", "我爱泥\two ai ni")) {
            assertNull(CommonReadings.build((words + alternative).asSequence(), priorities).previewCompressed("waini"))
        }
    }

    @Test fun compressedFirstSyllableOnlyDisplacesUnverifiedFragments() {
        val table = CommonReadings.build(sequenceOf("我爱你\two ai ni", "你好吗\tni hao ma"))
        for ((code, phrase) in listOf("waini" to "我爱你", "nhaoma" to "你好吗")) {
            val hits = table.lookup(code, false)
            assertEquals(phrase, table.partialLeader(code, hits, "歪尼"))
            assertNull(table.partialLeader(code, hits.excluding(setOf(phrase)), "歪尼"))
            assertNull(table.partialLeader(code, hits.copy(exact = listOf("外拟")), "外拟"))
        }
        val other = CommonReadings.build(sequenceOf("我爱你\two ai ni", "我爱泥\two ai ni"))
        assertNull(other.partialLeader("waini", other.lookup("waini", false), "歪尼"))
    }

    @Test fun wholeReadingsSurviveSingleCharacterAndDigitCollisions() {
        val table = CommonReadings.build(sequenceOf("我去\two qu", "我来\two lai", "你去\tni qu"))
        for ((code, word) in listOf("woqu" to "我去", "9678" to "我去", "96524" to "我来", "6478" to "你去")) {
            val hits = table.lookup(code, false)
            val prefix = word.take(1)
            val row = listOf(prefix, "卧铺", "心曲", "我取", word)
            assertEquals(listOf(word) + row.dropLast(1), hits.completePrefix(row))
            assertEquals(row, hits.completePrefix(row) { it == word })
            assertEquals(row, hits.excluding(setOf(word)).completePrefix(row))
            assertEquals(row, hits.copy(contextual = true).completePrefix(row))
            assertEquals(row.reversed(), hits.completePrefix(row.reversed()))
        }
    }

    @Test fun wholeSyllablesRetainExplicitNamesAndRepeatedChoices() {
        val row = listOf("吉安", "件", "见", "建")
        assertEquals("啊", ReadingContext.syllableHead("a", listOf("安", "啊"), null, null))
        assertEquals("见", ReadingContext.syllableHead("jian", row, null, ""))
        assertNull(ReadingContext.syllableHead("jian", row, null, "准备去"))
        assertNull(ReadingContext.syllableHead("ji'an", row, null, ""))
        assertEquals("建", ReadingContext.syllableHead("jian", row, "建", ""))
        assertEquals("先", ReadingContext.syllableHead("xian", listOf("西安","先"), null, null))
        assertNull(ReadingContext.syllableHead("xian", listOf("西安","先"), null, "陕西"))
        val table = org.fcitx.fcitx5.android.data.ranking.JiebaPos.parse("滑\tv\t2933\n猾\ta\t20")
        val head = listOf("化","花","华","话")
        assertEquals(head + listOf("滑","猾"), SyllableCharIndex.frequentBackups(
            head + listOf("猾","滑"), table::characterFrequency))
    }

    @Test fun rareFourthSlotsYieldOnlyWithReadingAndFrequencyEvidence() {
        val row = listOf("同", "通", "痛", "侗", "桶")
        val counts = mapOf("侗" to 12, "桶" to 2000)
        assertEquals("桶", SyllableCharIndex.frequentBackups(row, counts::getValue, "tong")[3])
        assertEquals(row, SyllableCharIndex.frequentBackups(row, { 0 }, "tong"))
        val fixed = listOf("化", "花", "华", "滑", "话")
        assertEquals(fixed, SyllableCharIndex.frequentBackups(fixed, { if (it == "滑") 5 else 5000 }, "hua"))
    }

    @Test fun frequentSingleCharactersKeepTheirReadingAndReachTheFirstPage() {
        val row = "化花华话画划滑哗桦猾華骅".map { it.toString() }
        val order = SyllableCharIndex.commonHead("hua", row) { it in listOf("话", "画", "滑", "划") }
        assertEquals("化花华滑话画划", order.joinToString(""))
        assertEquals(row.take(3), SyllableCharIndex.commonHead("hua", row.take(3)) { true })
        val generic = SyllableCharIndex.commonHead("other", row) { it == "划" || it == "哗" }
        assertEquals(listOf("化", "花", "华", "划", "哗"), generic.take(5))
        assertEquals(generic.distinct(), generic)
    }

    @Test fun contextualBoundaries() {
        val choices = listOf("三文鱼", "上万元")
        assertEquals("上万元", ReadingContext.preferred(choices, "项目预算： SWY"))
        assertEquals("三文鱼", ReadingContext.preferred(choices, "点一份swy"))
        assertNull(ReadingContext.preferred(choices, "预算。swy"))
        assertNull(ReadingContext.preferred(choices, "价值\nswy"))
        assertEquals("查理九世", ReadingContext.preferred(listOf("查理九世", "产品介绍"), "重读《cljs"))
    }

    @Test fun contextBreaksInitialTiesWithoutReplacingPinsOrExactSpellings() {
        val base = CommonReadings.Matches(emptyList(), listOf("三文鱼", "上万元"), emptyList())
        val price = base.inContext("整套设备价值swy")
        assertEquals("上万元", price.merge(listOf("三文鱼"), false).first())
        assertEquals("三文鱼", price.merge(listOf("三文鱼"), true).first())
        assertEquals("三文鱼", base.inContext("我想吃").abbreviated.first())
        assertSame(base, base.inContext("价值。"))
        val full = base.copy(exact = listOf("三文鱼"))
        assertSame(full, full.inContext("价值"))
        assertEquals("三文鱼", base.abbreviated.first())
    }

    @Test fun locationQuestionsRequireVerifiedCityAndFullInput() {
        val table = NineKeyFull.fromPacked(java.io.File("src/main/assets/lexicon/full.slx")
            .inputStream().use { PackedReadings.read(it) }, emptyMap())
        val empty = CommonReadings.NONE
        for ((code, expected) in listOf("nizaihangzhouma" to "你在杭州吗",
            "nizaiwuhanma" to "你在武汉吗", "niquguohangzhouma" to "你去过杭州吗",
            "nizhuzaiwuhanma" to "你住在武汉吗", "nixianzaizaishanghaima" to "你现在在上海吗",
            "niquguoshangbanma" to null, "nizhaibeijingma" to null,
            "nimenzaishanghaima" to "你们在上海吗", "nihaizaichangshama" to "你还在长沙吗",
            "ninzaishenzhenma" to "您在深圳吗", "nizaixianma" to "你在西安吗",
            "nizaishangbanma" to "你在上班吗", "nizaikaihuima" to "你在开会吗",
            "nizaichifanma" to "你在吃饭吗", "nizaishangbanm" to null, "nizaihangzhou" to null, "nizaihangma" to null)) {
            assertEquals(code, expected, empty.withPackedWord(code, table).wholePhrase(code))
        }
        val shortcut = empty.copy(abbreviated = listOf("自定义"))
        assertSame(shortcut, shortcut.withPackedWord("nizaihangzhouma", table))
    }

    @Test fun packedFullWordRequiresUniqueLettersAndDoesNotOverrideShortcuts() {
        val code = "jinjinyouwei"
        val digits = NineKeyCandidateRules.encodeDigits(code)
        val entry = "$digits=津津有味|jin'jin'you'wei"
        val table = NineKeyFull.parse(sequenceOf(entry))
        val db = CommonReadings.build(emptySequence())
        val empty = db.lookup(code, false)
        assertEquals(listOf("津津有味"), empty.withPackedWord(code, table).exact)
        assertSame(empty, empty.withPackedWord(code, null))
        assertSame(empty, empty.withPackedWord("kinjinyouwei", table))
        val tie = NineKeyFull.parse(sequenceOf("$entry|津津有为|jin'jin'you'wei"))
        assertSame(empty, empty.withPackedWord(code, tie))
        val shortcut = empty.copy(abbreviated = listOf("津津有味"))
        assertSame(shortcut, shortcut.withPackedWord(code, table))
    }

    @Test fun longSentencesRequireCompleteWordBoundariesAndRespectCancellation() {
        val path = "wo men ming tian yi qi chu fa".split(' ')
        val table = NineKeyFull.parse(emptySequence(), sequenceOf(
            "我们\two'men", "明天\tming'tian", "一起\tyi'qi", "出发\tchu'fa"))
        fun decode(parts: List<String>, check: () -> Unit = {}) =
            org.fcitx.fcitx5.android.input.candidates.sentence.LongSentenceWords.decode(
                listOf(parts), table, { true }, { null },
                org.fcitx.fcitx5.android.data.lm.LmScores.NONE, check)
        assertEquals(listOf("我们明天一起出发"), decode(path))
        assertTrue(decode(path.dropLast(1)).isEmpty())
        assertTrue(decode(path.dropLast(1) + "da").isEmpty())
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            decode(path) { throw java.util.concurrent.CancellationException() }
        }
    }

    @Test fun conversationalParticlesKeepReadingsAndYieldToAttestedWords() {
        val path = listOf("ni", "fang", "bian", "ma")
        val links = mapOf("ni" to "你", "ma" to "马")
        fun decode(vararg rows: String) =
            org.fcitx.fcitx5.android.input.candidates.sentence.LongSentenceWords.decode(
                listOf(path), NineKeyFull.parse(emptySequence(), rows.asSequence()), { true },
                links::get, org.fcitx.fcitx5.android.data.lm.LmScores.NONE)
        assertEquals(listOf("你方便吗"), decode("方便\tfang'bian"))
        assertTrue(decode("方便\tfang'bian", "你方便吗\tni'fang'bian'ma").isEmpty())
        assertTrue(decode("防备\tfang'bei").isEmpty())
    }

    @Test fun retroflexInitialsCanMixWithFullSyllablesWithoutSwallowingLetters() {
        val rows = mapOf("中华人民" to "zhong hua ren min", "城市生活" to "cheng shi sheng huo",
            "生活方式" to "sheng huo fang shi")
        val db = CommonReadings.build(rows.map { (word, reading) -> "$word\t$reading" }.asSequence())
        for ((word, reading) in rows) {
            val syllables = reading.split(' ')
            val initials = syllables.joinToString("") { it.take(1) }
            assertTrue(word in db.lookup(initials, false).abbreviated)
            assertTrue(word in db.lookup(reading.replace(" ", ""), false).exact)
            val tail = syllables.drop(1).joinToString("")
            assertTrue(word in db.lookup(syllables.first().take(2) + tail, false).abbreviated)
            assertFalse(word in db.lookup(syllables.first().take(3) + tail, false).abbreviated)
        }
        assertTrue("城市生活" in db.lookup("chshshhuo", false).abbreviated)
    }

    @Test fun completeMixedEvidenceRequiresASingleReading() {
        val phrase = "将奈之何\tjiang nai zhi he"
        val db = CommonReadings.build(sequenceOf(phrase))
        assertEquals("jiang nai zhi he", db.lookup("jiangnzhihe", false).uniqueMixedReading)
        assertNull(db.lookup("jiangnzhihe", false).excluding(setOf("将奈之何")).uniqueMixedReading)
        assertNull(db.lookup("jiangnaizhihe", false).uniqueMixedReading)
        assertNull(db.lookup("jnzh", false).uniqueMixedReading)
        for (other in listOf("江南之鹤\tjiang nan zhi he", "将奈之何\tjiang nan zhi he"))
            assertNull(CommonReadings.build(sequenceOf(phrase, other)).lookup("jiangnzhihe", false).uniqueMixedReading)
    }

    @Test fun mixedCompletionRemembersOnlyFullyConsumedSyllables() {
        val db = CommonReadings.build(sequenceOf("我明天去上班\two ming tian qu shang ban"))
        val hit = db.lookup("wmtqshangba", false)
        assertEquals("我明天去上班", hit.mixedCompletion)
        assertEquals("shang", hit.mixedPenultimate)
        assertNull(hit.excluding(setOf("我明天去上班")).mixedPenultimate)
        val abbreviated = db.lookup("womingtqsba", false)
        assertEquals("我明天去上班", abbreviated.mixedCompletion)
        assertNull(abbreviated.mixedPenultimate)
    }

    @Test fun mixedTailRequiresUniqueEvidenceAndAllPreviousSyllables() {
        val rows = listOf("津津有味\tjin jin you wei", "我不明白\two bu ming bai")
        val db = CommonReadings.build(rows.asSequence())
        assertEquals("津津有味", db.lookup("jjyouwe", false).mixedCompletion)
        assertEquals("我不明白", db.lookup("wobmingba", true).mixedCompletion)
        for (code in listOf("womingba", "wobmingbai", "wobmingb", "962646422"))
            assertNull(code, db.lookup(code, false).mixedCompletion)
        assertNull(db.lookup("jjyouwe", false).excluding(setOf("津津有味")).mixedCompletion)
        for (other in listOf("我不明摆\two bu ming bai", "我不明吧\two bu ming ba")) {
            assertNull(CommonReadings.build((rows + other).asSequence()).lookup("wobmingba", false).mixedCompletion)
        }
    }

    @Test fun sharedEndingsRequireMatchingStemsAndNeverOverrideAnExactReading() {
        val rows = listOf("常觉亏欠\tchang jue kui qian", "常觉愧疚\tchang jue kui jiu")
        val db = CommonReadings.build(rows.asSequence())
        assertNull(db.continuation("changjuekui"))
        assertEquals(listOf("常觉亏欠", "常觉愧疚"), db.sharedEndings("changjuekui"))
        assertTrue(db.sharedEndings("changjueku").isEmpty())
        assertEquals("常觉亏欠", db.continuation("changjuekuiq")?.word)
        for (extra in listOf("常觉亏\tchang jue kui", "常觉亏损\tchang jue kui sun")) {
            assertTrue(CommonReadings.build((rows + extra).asSequence()).sharedEndings("changjuekui").isEmpty())
        }
    }

    @Test fun crowdedFourDigitStripOnlyMovesAnExistingVerifiedChoice() {
        val db = CommonReadings.build(sequenceOf("春风化雨\tchun feng hua yu", "出发很远\tchu fa hen yuan"),
            frequencies = mapOf("春风化雨" to 109, "出发很远" to 99))
        val words = listOf("此", "充分发挥", "充分发言", "出发很远", "春风化雨")
        val hit = db.lookup("2349", false)
        assertEquals(listOf("此", "充分发挥", "春风化雨", "充分发言", "出发很远"),
            db.balanceFourDigits("2349", words, hit))
        assertSame(words, db.balanceFourDigits("2349", words, hit) { it == "春风化雨" })
        val prefix = db.balanceFourDigits("2349", words, hit) { it == words[2] }
        assertEquals(words.take(3), prefix.take(3))
        assertEquals("春风化雨", prefix[3])
        assertSame(words, db.balanceFourDigits("2349", words, hit.copy(exact = listOf(words[3]))) { it == words[2] })
        assertSame(words, db.balanceFourDigits("2349", words, hit.copy(contextual = true)))
        assertSame(words, db.balanceFourDigits("2349", words, hit.copy(exact = listOf(words[2]))))
        assertSame(words, db.balanceFourDigits("cfhy", words, hit))
        val absent = words.dropLast(1)
        assertSame(absent, db.balanceFourDigits("2349", absent, hit))
    }

    @Test fun wholeWordsOutrankAStalePrefixUsingShippedReadings() {
        val path = listOf(java.io.File("src/main/assets"), java.io.File("app/src/main/assets"))
            .first { it.isDirectory }.resolve("lexicon/readings.tsv")
        val lexicon = path.useLines { org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon.parse(it) }
        val priorities = requireNotNull(requireNotNull(path.parentFile).parentFile).resolve("ninekey/initials-priority.txt").readLines()
        val db = CommonReadings.build(lexicon.rows.asSequence(), priorities, lexicon.scores)
        for ((code, choices) in mapOf(
            "9262" to listOf("早啊", "亚麻", "早", "要啊", "亚纳", "我不明白"),
            "5599" to listOf("柳浪闻莺", "经济增长", "经济效益", "吉利星愿", "津津有味"))) {
            val ranked = db.balanceFourDigits(code, choices, db.lookup(code, true))
            assertEquals(choices.take(2), ranked.take(2))
            assertEquals(choices.last(), ranked[2])
            assertEquals(choices.sorted(), ranked.sorted())
        }
        for ((code, word) in mapOf("huankao" to "缓考", "shenqinghuankao" to "申请缓考",
            "huankaoshenqing" to "缓考申请", "huankaoshenqingbiao" to "缓考申请表",
            "jinji" to "紧急")) {
            val matches = db.lookup(code, false)
            assertEquals(code, word, matches.exact.firstOrNull())
            assertEquals(code, word, matches.merge(listOf("皇考", "换"), false).first())
        }
        for ((code, word) in mapOf("daiquji" to "待取件", "jjywe" to "津津有味",
            "yuqiongqianlim" to "欲穷千里目", "womingtianqushangb" to "我明天去上班")) {
            assertEquals(code, word, db.continuation(code)?.word)
        }
        val full = "jinjinyouwei"
        for (n in 7 until full.length) {
            val suggestion = db.continuation(full.take(n))
            assertEquals("津津有味", suggestion?.word)
            assertEquals(9, suggestion?.lastStart)
        }
        for (code in listOf("jinjin", "jinjinyouwu", "jjyw", full, "5465469"))
            assertNull(db.continuation(code))
        assertEquals("津津有味", db.lookup("jjyw", false).wholePhrase("jjyw"))
        val conflict = CommonReadings.build(sequenceOf("津津有味\tjin jin you wei", "津津有道\tjin jin you dao"),
            emptyList(), mapOf("津津有味" to 116, "津津有道" to 110))
        assertNull(conflict.continuation("jinjinyou"))
        assertEquals("津津有味", conflict.continuation("jinjinyouw")?.word)
        for ((code, target) in mapOf("jiemo" to "芥末", "swy" to "三文鱼", "cljs" to "查理九世",
                "tingqingchunde" to "挺青春的", "daiqujian" to "待取件", "shoushiwu" to "手势舞")) {
            assertTrue(code, target in db.lookup(code, false).words)
        }
        for ((code, word) in listOf("baicubao" to "白醋包", "chencubao" to "陈醋包",
                "baicaibao" to "白菜包", "suancaibao" to "酸菜包",
                "kuaididai" to "快递袋", "lajidaijia" to "垃圾袋架",
                "xiyiningzhu" to "洗衣凝珠", "shoujizhijia" to "手机支架",
                "jiangyoubao" to "酱油包", "tiaoliaobao" to "调料包")) {
            assertEquals(word, db.lookup(code, false).wholePhrase(code))
        }
        val happy = db.lookup("nikaixinma", false)
        assertEquals("你开心吗", happy.exact.firstOrNull())
        assertEquals("你开心吗", happy.wholePhrase("nikaixinma"))
        assertTrue("沃集鲜" in db.lookup("wojixian", false).exact)
        for (key in listOf("huyishi", "hys")) {
            assertTrue(key, "湖一师" in db.lookup(key, false).words)
        }
        for ((code, prefix, expected) in listOf(Triple("haolehaole", "还", "好了好了"),
                Triple("wbmb", "我把", "我不明白"), Triple("mlnb", "茉莉", "茉莉奶白"),
                Triple("jiangnaizhihe", "将乃至和", "将奈之何"),
                Triple("ruzhinaihe", "如之奈和", "如之奈何"),
                Triple("changjuekuiqian", "猖獗亏欠", "常觉亏欠"),
                Triple("changjuebuan", "猖獗不安", "常觉不安"),
                Triple("xinyoukuiqian", "心有亏钱", "心有亏欠"),
                Triple("zongjuedekuiqian", "总觉得亏钱", "总觉得亏欠"))) {
            val hits = db.lookup(code, true)
            val phrase = hits.wholePhrase(code)
            assertEquals(code, expected, phrase)
            val (words, tickets) = ExactPhrasePromotion.promote(arrayOf(prefix, expected), intArrayOf(0, 9), phrase)
            assertEquals(expected, words.first())
            assertEquals(9, tickets.first())
            if (code == "wbmb") assertFalse("我不满意" in hits.words)
        }
    }

    @Test fun omissionNeverSupplantsAnExactSpelling() {
        val db = CommonReadings.build(sequenceOf("纪念\tji nian", "金边\tjin bian"))
        val hit = db.lookup("jinian", true)
        assertEquals("纪念", hit.exact.first())
        assertTrue("金边" in hit.gridOnly && "金边" !in hit.words)
        assertTrue("金边" !in db.lookup("jinian", false).gridOnly)
    }

    @Test fun isolatedLongSlipRequiresCorrection() {
        val db = CommonReadings.build(sequenceOf("检索增强生成\tjian suo zeng qiang sheng cheng"))
        val key = "54267869364747647436424364"
        assertTrue("检索增强生成" in db.lookup(key, true).alternatives)
        assertTrue("检索增强生成" !in db.lookup(key, false).words)
    }

    @Test fun verifiedFourCharacterReadingBeatsUnknownSpliceUnlessProtected() {
        val db = CommonReadings.build(sequenceOf("一帆风顺\tyi fan feng shun"), emptyList(), mapOf("一帆风顺" to 150))
        val words = listOf("一番封顺", "一帆风顺", "一番")
        val hits = db.lookup("yifanfengshun", false)
        assertEquals("一帆风顺", db.orderAlternatives(words, null, hits, emptySet()).first())
        assertEquals(words.first(), db.orderAlternatives(words, null, hits, setOf(words.first())).first())
    }

    @Test fun repeatedDigitBackupsRequireCorrectionAndRespectHiddenChoices() {
        val db = CommonReadings.build(sequenceOf("武汉\twu han", "伊万\tyi wan"))
        val code = "988426"
        assertTrue("武汉" !in db.lookup(code, false).gridOnly)
        val overflow = db.lookup(code, true).gridOnly
        assertTrue("武汉" in overflow)
        assertTrue("武汉" !in db.extraInitials(code, emptyList(), setOf("武汉"), overflow))
    }

    @Test fun longNumericTyposIncludeVerticalNeighbors() {
        val phrase = "检索增强生成"
        val db = CommonReadings.build(sequenceOf("$phrase\tjian suo zeng qiang sheng cheng"))
        val code = "54267869364745647436424364"
        assertTrue(phrase in db.lookup(code, true).alternatives)
        assertTrue(phrase !in db.lookup(code, false).words)
    }

    @Test fun longSpellingCorrectionRequiresOneEditAndRespectsSwitch() {
        val phrase = "我等会儿给你打电话"
        val db = CommonReadings.build(sequenceOf("$phrase\two deng hui er gei ni da dian hua"))
        val swapped = "wodenghuiereginidadianhua"
        for (code in listOf(swapped, NineKeyCandidateRules.encodeDigits(swapped))) {
            assertTrue(phrase in db.lookup(code, true).alternatives)
            assertTrue(phrase !in db.lookup(code, false).words)
            assertTrue(phrase !in db.lookup(code + code.last(), true).words)
        }
    }

    @Test fun numericMixedCollisionsKeepGridOverflowWithoutChangingTheFront() {
        val rows = listOf("武义县", "问一下", "伍子胥", "乌衣巷", "早自习", "晚自习")
            .zip(listOf("wu yi xian", "wen yi xia", "wu zi xu", "wu yi xiang", "zao zi xi", "wan zi xi"))
        val db = CommonReadings.build(rows.asSequence().map { (word, reading) -> "$word\t$reading" })
        val matches = db.lookup("9949", false)
        assertTrue(matches.gridOnly.isNotEmpty())
        db.trimQueries()
        val tail = db.extraInitials("9949", matches.words, emptySet(), matches.gridOnly)
        assertTrue(rows.all { it.first in matches.words || it.first in tail })
        assertTrue(tail.none { it in matches.words })
        assertTrue(db.extraInitials("9949", matches.words, tail.toSet(), matches.gridOnly).isEmpty())
    }

    @Test fun verifiedLongCompletionKeepsOtherChoicesAndHonorsFiltering() {
        val index = CommonReadings.build(sequenceOf("床单\tchuang dan", "船歌\tchuan ge"),
            frequencies = mapOf("床单" to 136))
        assertEquals("床单", index.longCompletion("2482643", listOf("床单"), "船歌"))
        assertEquals("床单", index.longCompletion("chuangd", listOf("床单"), "传递"))
        assertNull(index.longCompletion("chuangf", listOf("床单"), "传递"))
        assertNull(index.longCompletion("2482643", emptyList(), "船歌"))
        val words = listOf("装修", "秀彬主观题", "主", "住")
        val matches = index.lookup("94824694", false)
        assertEquals(listOf("装修", "主", "住", "秀彬主观题"), index.orderAlternatives(words, null, matches, emptySet()))
        assertEquals(words, index.orderAlternatives(words, null, matches, setOf(words[1])))
    }

    @Test fun longSyllablePairsKeepDistinctFinalInitialsAndRespectSideSelection() {
        val index = CommonReadings.build(sequenceOf("庄子\tzhuang zi", "装修\tzhuang xiu",
            "装置\tzhuang zhi", "装卸\tzhuang xie", "创新\tchuang xin"),
            frequencies = mapOf("庄子" to 143, "装置" to 189, "装修" to 140, "装卸" to 132))
        assertEquals(listOf("装置", "装修", "庄子", "装卸"), index.longHeadPairs("9482649", null, emptySet()))
        assertEquals(listOf("庄子", "装修", "装卸"), index.longHeadPairs("9482649", "zhuang", setOf("装置")))
        assertTrue(index.longHeadPairs("9482649", "chuang", emptySet()).isEmpty())
        assertEquals("zhuang x", index.previewSpelling("装修", "9482649"))
        assertEquals("chuang x", index.previewSpelling("创新", "2482649"))
        assertNull(index.previewSpelling("装修", "2482649"))
    }

    @Test fun shortSideSelectionResolvesOnlyVerifiedInitials() {
        val index = CommonReadings.build(sequenceOf("幼儿园\tyou er yuan", "现代性\txian dai xing"))
        assertEquals(listOf("现代性"), index.initialSelection("939", "xdx", emptySet()))
        assertEquals(listOf("幼儿园"), index.initialSelection("939", "yey", emptySet()))
        assertTrue(index.initialSelection("939", "yey", setOf("幼儿园")).isEmpty())
        assertTrue(index.initialSelection("938", "xdx", emptySet()).isEmpty())
    }

    @Test fun narrowSideColumnUsesOnlyMatchingMixedSpelling() {
        val db = CommonReadings.build(sequenceOf("高铁站\tgao'tie'zhan", "杭州站\thang'zhou'zhan"))
        assertEquals("gao", db.sideHints("42689", emptySet())["高铁站"])
        assertTrue(db.sideHints("42689", setOf("高铁站")).isEmpty())
        assertTrue(db.sideHints("42688", emptySet()).isEmpty())
        assertTrue(db.sideHints("99", emptySet()).isEmpty())
    }

    @Test fun domainCoverageAcrossLayoutsAndSpellingModes() {
        val root = listOf(java.io.File("."), java.io.File("..")).first {
            it.resolve("tools/lexicon/tests/domains.tsv").isFile
        }
        val assets = root.resolve("app/src/main/assets")
        val rows = assets.resolve("lexicon/readings.tsv").readLines()
        val scores = rows.associate { it.substringBefore('\t') to it.substringAfterLast('\t').toInt() }
        val db = CommonReadings.build(rows.asSequence(), assets.resolve("ninekey/initials-priority.txt").readLines(), scores)
        for ((mixed, word) in mapOf("shanghhq" to "上海虹桥", "nanjnz" to "南京南站", "beijnz" to "北京南站")) {
            for (code in listOf(mixed, NineKeyCandidateRules.encodeDigits(mixed))) {
                assertTrue("$code $word", word in db.lookup(code, false).abbreviated)
            }
        }
        val cold = CommonReadings.build(CommonReadings.startupReadings.asSequence())
        for (row in CommonReadings.startupReadings) {
            val (word, reading) = row.split('\t')
            val letters = reading.replace("'", "")
            for (code in listOf(letters, NineKeyCandidateRules.encodeDigits(letters))) {
                assertEquals(code, word, cold.lookup(code, true).exact.firstOrNull())
                assertTrue("$code $word", word in db.lookup(code, true).exact)
            }
        }
        for ((code, word) in mapOf("34" to "导航", "99" to "音乐", "96" to "外卖", "9469" to "音乐", "9246" to "外卖")) {
            val leaders = when (code) {
                "96" -> listOf("我", "握", "我们")
                "99" -> listOf("现在", "谢谢", "终于")
                else -> emptyList()
            }
            val before = leaders + List(26) { "prefix$it" } + word
            val pool = db.priorityGrid(code, before)
            val grid = NineKeyChoicePolicy.reservePriorityGrid(before, pool, emptySet())
            assertEquals(before.take(2), grid.take(2))
            assertTrue("$code $word $pool", word in grid.take(4))
            assertEquals(1, grid.count { it == word })
            assertFalse(word in NineKeyChoicePolicy.reservePriorityGrid(before.dropLast(1), pool, setOf(word)))
            assertNotNull(db.previewSpelling(word, code))
        }
        val samples = root.resolve("tools/lexicon/tests/domains.tsv").readLines()
        val misses = mutableMapOf<String, MutableList<String>>()
        for (row in samples) {
            val (word, reading, category) = row.split('\t')
            val parts = reading.split('\'')
            val full = parts.joinToString("")
            val variants = mapOf(
                "full" to full,
                "initials" to parts.joinToString("") { it.take(1) },
                "short" to parts.first().take(1) + parts.drop(1).joinToString(""),
                "mixed" to parts.first() + parts.drop(1).joinToString("") { it.take(1) },
                "repeat" to full.first() + full
            )
            for ((mode, spelling) in variants) {
                for ((layout, code) in listOf("26" to spelling, "9" to NineKeyCandidateRules.encodeDigits(spelling))) {
                    val result = db.lookup(code, true)
                    assertEquals(result.words.distinct(), result.words)
                    val lost = misses.getOrPut("$layout/$mode") { mutableListOf() }
                    if (word !in result.words) lost.add("$category-$word")
                    if (mode == "initials") {
                        val extra = if (layout == "9") db.extraInitials(code, result.words, emptySet())
                            else db.letterTail(code, result.words.toTypedArray())
                        val gridLost = misses.getOrPut("$layout/grid") { mutableListOf() }
                        if (word !in result.words && word !in extra) gridLost.add("$category-$word")
                    }
                }
            }
        }
        for ((mode, lost) in misses) {
            val hits = samples.size - lost.size
            println("$mode $hits hits, missing $lost")
            val allowed = when (mode) {
                "26/initials" -> 3
                "9/initials" -> 6
                else -> 0
            }
            assertTrue("$mode $lost", lost.size <= allowed)
        }
    }

    @Test fun letterTailIncludesOnlySameInitialsEvenWhenDigitsCollide() {
        val table = CommonReadings.build(sequenceOf("微信\twei xin", "巫峡\twu xia", "音乐\tyin yue"))
        assertEquals(listOf("巫峡"), table.letterTail("wx", arrayOf("微信")))
        assertEquals(emptyList<String>(), table.letterTail("99", emptyArray()))
    }

    @Test fun delayedPrefixesCannotDisplaceVerifiedLongMixedReading() {
        val data = CommonReadings.build(sequenceOf("先别着急\txian'bie'zhao'ji", "先不着急\txian'bu'zhao'ji"))
        val matches = data.lookup("9426295", false)
        val prefixes = List(25) { "词$it" }
        val result = NineKeyChoicePolicy.retainMixed(prefixes, matches, 7, "先别着急")
        assertEquals("先别着急", result.first())
        assertTrue("先不着急" in result.take(12))
        assertEquals(prefixes, result.filter { it in prefixes })
        assertEquals(prefixes, NineKeyChoicePolicy.retainMixed(prefixes, matches.copy(exact = listOf("全拼")), 7, "先别着急"))
    }

    @Test fun fullPriorityBucketCannotCrowdOutVerifiedNames() {
        val rows = (0..12).map { "词" + ('甲'.code + it).toChar() }
        val data = CommonReadings.build(rows.asSequence().map { "$it\tci yu" } +
            sequenceOf("参与\tcan yu\t日常词语"), rows)
        val scores = mapOf("cy" to rows.take(6).map {
            org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex.Entry(it, 1f)
        })
        val result = data.gridInitials("29", emptyList(), emptySet(), scores)
        assertTrue("参与" in result)
        assertEquals(result.distinct(), result)
    }

    @Test fun crowdedInitialsKeepCuratedPairsBelowFrequencyLeaders() {
        val rows = (0..8).map { "词" + ('甲'.code + it).toChar() }
        val data = CommonReadings.build(rows.asSequence().map { "$it\tci yu" } +
            sequenceOf("参与\tcan yu\t日常词语", "茶叶\tcha ye\t日常词语"), listOf(rows.last()))
        val scores = mapOf("cy" to rows.take(6).map {
            org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex.Entry(it, 1f)
        })
        val extra = data.gridInitials("29", emptyList(), setOf("茶叶"), scores)
        assertEquals(rows.take(6) + rows.last() + "参与", extra)
    }

    @Test fun expandedInitialsRequireBothIndexesAndSkipTheStripAndHiddenWords() {
        val rows = (0..9).map { "词" + ('甲'.code + it).toChar() }
        val data = CommonReadings.build(rows.asSequence().map { "$it\tci yu" })
        val scores = mapOf("cy" to (rows + "差异").mapIndexed { rank, word ->
            org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex.Entry(word, rank.toFloat())
        })
        assertEquals(rows.subList(2, 8).reversed(), data.gridInitials("29", listOf(rows[9]), setOf(rows[8]), scores))
        assertTrue(data.gridInitials("28", emptyList(), emptySet(), scores).isEmpty())
    }

    @Test fun longAbbreviationGetsOneOptionalCorrectionWithoutInventingAReading() {
        val word = "雅鲁藏布大峡谷"
        val data = CommonReadings.build(sequenceOf("$word\tya lu zang bu da xia gu"))
        for (code in listOf("ylcbdxg", "yalcbdxg", "9522394", "92522394")) {
            assertTrue(word !in data.lookup(code, false).words)
            assertTrue(code, word in data.lookup(code, true).alternatives)
            assertFalse(word in data.lookup(code, true).exact)
        }
        val ambiguous = CommonReadings.build(sequenceOf("甲乙丙丁戊己\tjia yi bing ding wu ji", "甲乙丙丁戊庚\tjia yi bing ding wu geng"))
        assertTrue(ambiguous.lookup("jybdwx", true).alternatives.isEmpty())
    }

    @Test fun onePassReadingsRetainCanonicalBoundariesAndRejectBadRows() {
        val data = CommonReadings.build(sequenceOf("满意\t  man'' yi  ", "错误\tcuo", "无效\twu x!ao"))
        assertEquals("man yi", data.readingOf("满意", "manyi"))
        assertEquals(listOf("满意"), data.exactWords("62694"))
        assertTrue("满意" in data.lookup("my", false).abbreviated)
        assertTrue(data.exactWords("cuo").isEmpty())
        assertTrue(data.exactWords("wuxao").isEmpty())
    }

    @Test fun externalInitialsRequireActualFullTableEvidence() {
        val data = CommonReadings.build(emptySequence(), listOf("计算机"))
        assertNull(data.externalInitial("575") { null })
        assertNull(data.externalInitial("574") { "ji'suan'ji" })
        assertEquals("计算机", data.externalInitial("575") { "ji'suan'ji" })
    }

    @Test fun mixedLastInitialOnlyResolvesTrueHomophones() {
        val data = CommonReadings.build(sequenceOf(
            "满意\tman yi", "蛮夷\tman yi", "蔓延\tman yan"))
        val partial = data.lookup("many", true)
        assertEquals("满意", data.partialLeader("many", partial, "蛮夷"))
        assertNull(data.partialLeader("many", partial, "蔓延"))
        assertNull(data.partialLeader("many", partial.excluding(setOf("满意")), "蛮夷"))
        assertNull(data.partialLeader("manyi", data.lookup("manyi", true), "蛮夷"))
    }

    @Test fun dailyRepliesUseOnlyOneSlotAndOnlyForExistingCharacters() {
        val data = CommonReadings.build(sequenceOf(
            "好啊\thao a\t日常交流", "好的\thao de\t日常交流",
            "好吧\thao ba\t日常交流", "好呀\thao ya\t日常交流"))
        val original = listOf("和", "会", "很", "后", "好")
        assertEquals(listOf("和", "会", "好", "很", "后"), data.balancePrefix(original))
        assertEquals(original.take(4), data.balancePrefix(original.take(4)))
    }

    @Test fun appInitialRequiresAttestedReadingAndRespectsSuppression() {
        val data = CommonReadings.build(sequenceOf("西红柿\txi hong shi", "小红书\txiao hong shu"))
        val apps = setOf("小红书")
        assertEquals("小红书", data.appInitial("xhs", apps))
        assertEquals("小红书", data.appInitial("947", apps))
        assertNull(data.appInitial("xhz", apps))
        val base = data.lookup("xhs", false)
        val result = base.withInitial(data.appInitial("xhs", apps))
        assertEquals("小红书", result.abbreviated.first())
        assertTrue("小红书" !in result.excluding(apps).words)
        assertEquals("西红柿", base.abbreviated.first())
    }

    @Test fun twoSyllableMixedDigitsSurviveCrowdedInitialsWithoutRevivingHiddenWords() {
        val rows = (0..15).map { "西湖" + ('甲' + it) + "\txi hu jing" }
        val data = CommonReadings.build((rows + listOf("字节\tzi jie", "资料\tzi liao")).asSequence())
        val visible = data.lookup("945", false).abbreviated
        val tail = data.extraInitials("945", visible, setOf("资料"))
        val original = rows.map { it.substringBefore('\t') }
        val ranked = data.reserveMixed("945", original + tail, setOf("资料"))
        assertEquals(original.take(8), ranked.take(8))
        assertEquals("字节", ranked[8])
        assertEquals(1, ranked.count { it == "字节" })
        assertFalse("资料" in ranked)
        assertTrue("字节" in tail)
        assertTrue("资料" !in tail)
        assertTrue(data.extraInitials("945", visible + "字节", emptySet()).none { it == "字节" })
        assertTrue("字节" !in data.extraInitials("944", visible, emptySet()))
    }

    @Test fun longInitialsAndMixedCollisions() {
        val db = CommonReadings.build(sequenceOf("今天吃什么\tjin tian chi shen me"))
        assertEquals("jtcsm", db.commitSpelling("今天吃什么", "58276"))
        assertEquals("今天吃什么", db.initialWords("58276").single().first)
        assertEquals(listOf("今天吃什么"), db.initialSelection("58276", "jtcsm", emptySet()))
        assertTrue(db.initialSelection("58276", "jtdsm", emptySet()).isEmpty())
        val mixed = listOf("今晚", "今天", "金华", "机场", "机场线")
        val initials = db.initialWords("58276")
        val ordered = SharedCandidateOrder.reserveInitial(mixed, initials, 5, 2)
        assertEquals(mixed.take(4) + "今天吃什么" + "机场线", ordered)
        assertEquals(mixed, SharedCandidateOrder.reserveInitial(mixed, initials, 5, 5))
        val other = listOf("九天吃什么" to "full") + initials
        assertEquals("今天吃什么", SharedCandidateOrder.reserveInitial(mixed, other, 5, 2,
            mapOf("今天吃什么" to 108, "机场线" to 90))[4])
    }

    @Test fun selectedWordOwnsItsLearnedLetterCode() {
        val db = CommonReadings.build(sequenceOf("巴马\tba ma", "操场\tcao chang"))
        assertEquals("caoc", db.commitSpelling("操场", "2262"))
        assertEquals("bama", db.commitSpelling("巴马", "2262"))
        assertNull(db.commitSpelling("操场", "345"))
    }

    @Test fun mixedDigitsCoverDifferentFirstSyllablesBeforeRepeatingOne() {
        val data = CommonReadings.build(sequenceOf(
            "简拼\tjian pin", "键盘\tjian pan", "剪切\tjian qie",
            "连胜\tlian sheng", "角球\tjiao qiu"
        ))
        val front = (1..8).map { it.toString() }
        val tail = data.extraInitials("54267", front, emptySet())
        val words = data.reserveMixed("54267", front + tail, emptySet())
        assertEquals(listOf("简拼", "连胜", "角球", "键盘", "剪切"), words.drop(8))
    }

    @Test fun denseDigitTailKeepsTheFirstPageAndExcludesHiddenWords() {
        val words = (0..80).map { "词" + ('甲'.code + it).toChar() }
        val db = CommonReadings.build(words.asSequence().map { "$it\tguo yuan" })
        val tail = db.extraInitials("49", words.take(12), setOf(words[12]))
        assertEquals(words.drop(13).take(48), tail)
    }

    @Test fun digitTailKeepsInitialsOutsideTheMixedQuotaWithoutDuplicates() {
        val words = (0..39).map { "词${('甲'.code + it).toChar()}" }
        val data = CommonReadings.build(words.asSequence().map { "$it\tguo yuan" })
        val tail = data.extraInitials("49", words.take(12), setOf(words[12]))
        assertEquals(words.drop(13).take(24), tail)
    }

    @Test fun sameSpellingDependsOnTheLocalSentence() {
        val db = CommonReadings.build(sequenceOf("威信\twei xin", "微信\twei xin", "烟酒\tyan jiu", "研究\tyan jiu"))
        for (code in listOf("weixin", "934946")) {
            val matches = db.lookup(code, true)
            assertEquals("微信", matches.inContext("加个").exact.first())
            assertEquals("威信", matches.inContext("树立").exact.first())
        }
        assertEquals("研究", db.lookup("yanjiu", true).inContext("进行").exact.first())
    }

    @Test fun contextBreaksExactTiesOnlyAndNeverLeaksBetweenSessions() {
        val db = CommonReadings.build(sequenceOf("权力\tquan li", "权利\tquan li", "全力\tquan li", "满意\tman yi"))
        val base = db.lookup("quanli", true)
        assertEquals("全力",base.inContext("我会尽quanli").merge(listOf("权力"),false).first())
        assertEquals("权利",base.inContext("享有的").merge(listOf("权力"),false).first())
        assertEquals("权力",base.inContext("享有的").merge(listOf("权力"),true).first())
        assertEquals("权力",db.lookup("quanli",true).exact.first())
        assertEquals("满意",db.lookup("mannyi",true).repeatedKey)
        assertEquals(null,db.lookup("mannyi",false).repeatedKey)
    }

    private val index = CommonReadings.build(sequenceOf(
        "社会科学\tshe hui ke xue", "没有\tmei'you\t常用", "2026\t没有\tmei you",
        "重庆\tchong qing", "重庆\tzhong qing", "你好\tni hao", "坏数据\tbad!", "干\tgan"
    ))

    @Test fun rankedDigitInitialsSurviveTruncationButNeverInventReadings() {
        val source = (0..15).map { "词${('甲'.code + it).toChar()}\tguo yuan" } +
            listOf("华为\thua wei", "还有\thai you")
        val lookup = CommonReadings.build(source.asSequence(), listOf("还有", "华为", "不存在"))
        val matches = lookup.lookup("49", false)
        assertEquals(listOf("还有", "华为"), matches.abbreviated.take(2))
        assertEquals(14, matches.abbreviated.distinct().size)
        val original = CommonReadings.build(source.asSequence()).lookup("49", false)
        assertEquals(original.abbreviated, matches.abbreviated.drop(2))
        assertEquals(listOf("华为"), matches.excluding(setOf("还有")).priorityInitials)
        assertEquals(listOf("华为"), lookup.lookup("hw", false).abbreviated)
        assertTrue(lookup.lookup("hw", false).priorityInitials.isEmpty())
        assertEquals(listOf("华为"), lookup.exactWords("482934"))
        val result = NineKeyPrefixChoices.reserve(listOf("我", "握", "卧"), matches, true)
        assertEquals(listOf("我", "握", "还有"), result.take(3))
        val dense = listOf("于", "语", "与", "育", "鱼")
        assertEquals(dense, NineKeyPrefixChoices.reserve(dense, matches, true, alternateCount = 14).take(5))
    }

    @Test fun longInitialsReflectTheWinningWordOnlyOnMatchingDigits() {
        val table = CommonReadings.build(sequenceOf("王者荣耀\twang zhe rong yao", "无畏契约\twu wei qi yue"))
        assertEquals("wzry", table.initialsOf("王者荣耀", "9979"))
        assertEquals("wwqy", table.initialsOf("无畏契约", "9979"))
        assertNull(table.initialsOf("王者荣耀", "9978"))
        assertNull(table.initialsOf("王者荣耀", "92649437664926"))
    }

    @Test fun bothLayoutsShareOnlyValidatedReadings() {
        assertEquals(listOf("没有"), index.exactWords("634968"))
        assertEquals(listOf("没有"), index.exactWords("meiyou"))
        assertEquals("chong qing", index.readingOf("重庆", "246647464"))
        assertEquals("zhong qing", index.readingOf("重庆", "zhongqing"))
        assertNull(index.readingOf("重庆", "cq"))
        assertTrue(index.exactWords("426").isEmpty())
        assertTrue(index.lookup("bad!", true).words.isEmpty())
    }

    @Test fun mixedAndInitialsRespectExistingFirstAndExplicitRemovals() {
        for (code in listOf("shkx", "shehkx", "shkxue", "7459", "743459")) {
            val result = index.lookup(code, false)
            assertTrue(code, "社会科学" in result.abbreviated)
            assertEquals(listOf("首选", "社会科学"), result.merge(listOf("首选"), false))
            assertTrue(result.excluding(setOf("社会科学")).words.isEmpty())
        }
    }

    @Test fun uniqueMixedSpellingCanLeadAChainOfInitialsButNeverAPersonalChoice() {
        val mixed = index.lookup("743459", false)
        val raw = listOf("上海大歌剧院")
        assertEquals("社会科学", mixed.merge(raw, false, preferMixed = true).first())
        assertEquals(raw.first(), mixed.merge(raw, true, preferMixed = true).first())
        val both = mixed.copy(abbreviated = listOf("甲乙", "丙丁"))
        assertEquals(raw.first(), both.merge(raw, false, preferMixed = true).first())
    }

    @Test fun typoAlternativesNeverDisplaceAnExactMatch() {
        for (code in listOf("meiyuo", "meiyiu", "meiyyou", "meiyu", "634986")) {
            assertTrue(code, "没有" in index.lookup(code, true).alternatives)
            assertFalse(code, "没有" in index.lookup(code, false).alternatives)
            assertEquals("原词", index.lookup(code, true).merge(listOf("原词"), false).first())
        }
        assertTrue("没有" in index.lookup("meiyo", false).alternatives)
        assertTrue(index.lookup("meiyou", true).alternatives.isEmpty())
    }

    @Test fun nineKeyTypoCanAlsoBeAnotherLegitimateSpelling() {
        val dict = CommonReadings.build(sequenceOf("米兰\tmi lan", "你好\tni hao"))
        val hits = dict.lookup("64526", true)
        assertEquals(listOf("米兰"), hits.exact)
        assertTrue("你好" in hits.alternatives)
        assertEquals("米兰", hits.merge(listOf("米兰"), false).first())
        assertFalse("你好" in dict.lookup("64526", false).words)
    }

    @Test fun longCorrectionFitsBesideTheOriginal() {
        val hits = index.lookup("shehuikexu", true)
        val result = hits.merge(listOf("原候选", "社", "社会"), false)
        assertEquals(listOf("原候选", "社会科学"), result.take(2))
    }

    @Test fun transpositionSurvivesCrowdedDigitCorrections() {
        val words = CommonReadings.build(sequenceOf(
            "蛤蜊\tge li", "格力\tge li", "别急\tbie ji", "街机\tjie ji",
            "设计\tshe ji", "斐济\tfei ji"
        ))
        // 33454 with its second and third digits swapped.
        val hits = words.lookup("34354", true)
        assertEquals("斐济", hits.alternatives.first())
        assertEquals(6, hits.alternatives.size)
        assertTrue("设计" in hits.alternatives)
        assertFalse("斐济" in words.lookup("34354", false).words)
    }

    @Test fun missingRepeatedDigitSurvivesAnExactMatchAndCrowdedAlternatives() {
        val dict = CommonReadings.build(sequenceOf(
            "英国\tying guo", "中国\tzhong guo", "甲乙\thing guo", "甲丙\ting guo",
            "甲丁\tying huo", "乙丙\tying hun", "乙丁\tying gun", "甲戊\tying guo"
        ))
        val hits = dict.lookup("9464486", true)
        assertEquals("英国", hits.exact.first())
        assertTrue("中国" in hits.alternatives.take(4))
        assertFalse("中国" in dict.lookup("9464486", false).words)
    }

    @Test fun promoteWithoutDuplicatingOrOverridingPersonalChoice() {
        val result = index.lookup("634968", true)
        val before = listOf("煤油", "美油", "没有")
        assertEquals(listOf("没有", "煤油", "美油"), result.merge(before, false))
        assertEquals(listOf("煤油", "没有", "美油"), result.merge(before, true))
    }

    @Test fun crowdedCorrectionsNeverFloodTheLeadingStrip() {
        val native = listOf("菜刀", "菜单", "才到", "猜到", "彩蛋", "财大")
        val guesses = listOf("盖饭", "赤道", "巴厘岛", "参见")
        val hits = CommonReadings.Matches(emptyList(), emptyList(), guesses)
        val merged = hits.merge(native, false)
        assertEquals(native.take(5), merged.take(5))
        assertTrue(merged.containsAll(guesses))
        val personal = hits.copy(exact = listOf("菜单")).merge(native, true)
        assertEquals(native.take(5), personal.take(5))
        assertEquals("菜刀", personal.first())
        assertEquals(personal.distinct(), personal)
    }

    @Test fun mixedSpellingCanEnterFullInitialBucket() {
        val rows = (0..12).map { "一二三" + ('啊' + it) + "	yi guo ni yi" } + "音乐	yin yue"
        val index = CommonReadings.build(rows.asSequence(), listOf("音乐"))
        assertEquals("音乐", index.lookup("9469", false).abbreviated.first())
        assertTrue("音乐" !in index.lookup("ygny", false).abbreviated)
    }

    @Test fun preferredInitialsAreNotInterchangeableAcrossLetters() {
        val table = CommonReadings.build(sequenceOf("地铁站\tdi tie zhan", "等同志\tdeng tong zhi"), listOf("地铁站"))
        assertEquals(listOf("地铁站"), table.lookup("dtz", false).priorityInitials)
        assertTrue(table.lookup("duz", false).priorityInitials.isEmpty())
        assertTrue(table.lookup("di", false).priorityInitials.isEmpty())
    }

    @Test fun displayedWordConstrainsDigitsWithoutGuessingPhonetics() {
        val table = CommonReadings.build(sequenceOf("出租车\tchu zu che", "医院\tyi yuan", "电影院\tdian ying yuan"))
        assertEquals("czc", table.previewSpelling("出租车", "292"))
        assertEquals("yi y", table.previewSpelling("医院", "949"))
        assertEquals("dian y y", table.previewSpelling("电影院", "342699"))
        assertEquals(null, table.previewSpelling("医院", "948"))
        assertEquals(null, table.previewSpelling("医院", "949826"))
        assertEquals(null, table.previewSpelling("未知", "292"))
    }

    @Test fun shortDigitsPreserveHeadAndOnlyPromoteAttestedChoices() {
        val index = CommonReadings.build(sequenceOf("我们\two'men", "外卖\twai'mai", "项目\txiang'mu", "怎么\tzen'me"),
            listOf("我们", "外卖", "项目", "怎么"))
        val before = listOf("我", "握", "我们", "窝", "卧", "外卖", "怎么", "项目")
        val after = index.diversifyShort("96", before)
        assertEquals(before.take(3), after.take(3))
        assertEquals(before.sorted(), after.sorted())
        assertEquals(listOf("项目", "怎么"), after.drop(3).take(2))
        assertEquals(before, index.diversifyShort("966", before))
    }
}
