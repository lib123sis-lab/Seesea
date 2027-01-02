// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DirectLanguageQualityTest {
    @Test fun intentionClausesFavorVolitionalVerbsWithoutChangingIsolatedHomophones() {
        val table = CodeTable(File("src/main/assets/keyboards/ja.bin").inputStream())
        val isolated = table.japanese("いこう")
        assertTrue("以降" in isolated)
        for ((raw, expected) in mapOf(
            "えきにいこうとおもいます" to "駅に行こうと思います",
            "わたしはがっこうにいこうとおもっています" to "私は学校に行こうと思っています",
            "ほんをよもうとおもっていました" to "本を読もうと思っていました",
            "みずをのもうとおもいます" to "水を飲もうと思います",
            "ほんをかおうとおもいます" to "本を買おうと思います"
        )) {
            val words = table.japanese(raw)
            assertEquals(raw, words.first())
            assertTrue("$raw $words", expected in words.take(3))
            assertEquals(expected, words.first { word -> word.any { it in '㐀'..'鿿' } })
        }
        assertEquals(isolated, table.japanese("いこう"))
    }

    @Test fun dictionaryAndInflectionsComposeWithoutLosingKana() {
        val table = CodeTable(File("src/main/assets/keyboards/ja.bin").inputStream())
        val cases = mapOf(
            "ほんをよんだことがあります" to "本を読んだことがあります",
            "みずをのんだほうがいいです" to "水を飲んだほうがいいです",
            "ほんをよんでおきました" to "本を読んでおきました",
            "ほんをかってみました" to "本を買ってみました",
            "にほんごをはなすことができます" to "日本語を話すことができます",
            "ほんをよむことにしました" to "本を読むことにしました",
            "みずをのんでしまいました" to "水を飲んでしまいました",
            "ほんをかうつもりです" to "本を買うつもりです",
            "えきについたられんらくしてください" to "駅に着いたら連絡してください",
            "がっこうにいってからほんをよみます" to "学校に行ってから本を読みます",
            "ほんをよんだらみずをのみます" to "本を読んだら水を飲みます",
            "がっこうにいくまえにほんをよみます" to "学校に行く前に本を読みます",
            "あしたとうきょうにいくよていです" to "明日東京に行く予定です",
            "にほんにいくとおもいます" to "日本に行くと思います",
            "ほんをよまなかった" to "本を読まなかった",
            "ほんをよんでいます" to "本を読んでいます",
            "みずをのんでください" to "水を飲んでください",
            "がっこうにいかなければなりません" to "学校に行かなければなりません",
            "にほんにいきたいとおもいます" to "日本に行きたいと思います",
            "おしえていただけますか" to "教えていただけますか",
            "わたしはがっこうにいきます" to "私は学校に行きます",
            "あしたとうきょうにいきます" to "明日東京に行きます",
            "にほんごをべんきょうしました" to "日本語を勉強しました",
            "みずをのみたいです" to "水を飲みたいです",
            "きのうはがっこうにいきませんでした" to "昨日は学校に行きませんでした")
        for ((kana, expected) in cases) {
            val words = table.japanese(kana)
            assertEquals(kana, words.first())
            assertEquals("Unexpected best conversion in $words", expected,
                words.firstOrNull { word -> word.any { it in '㐀'..'鿿' } })
            assertFalse(words.any { "月光に行" in it || "新木ます" in it || "読んで今須" in it })
            assertEquals(words.distinct(), words)
        }
        assertTrue("日本" in table.japanese("にほん"))
        for ((keys, word) in listOf("honwoyondeimasu" to "本を読んでいます",
            "gakkouniikanakerebanarimasen" to "学校に行かなければなりません",
            "oshieteitadakemasuka" to "教えていただけますか")) {
            assertTrue(word in table.japanese(EastAsianText.japanese(keys)))
        }
    }

    @Test fun subjectsChangeVerbFormsAndPreserveAlternatives() {
        val rank: (String, String, String, List<String>) -> List<String> = InflectedCompletion::rank
        fun after(lang: String, first: String, second: String, typed: String) =
            InflectedCompletion.rank(lang, second, typed, emptyList(), first).first()
        assertEquals("comprend", after("fr","on","ne","com"))
        assertEquals("compris", after("fr","ils","ont","com"))
        assertEquals("geschrieben", after("de","du","hast","gesch"))
        assertEquals("gekommen", after("de","er","ist","gek"))
        assertEquals("школы", after("ru","из","новой","шк"))
        assertEquals("школой", after("ru","с","новой","шк"))
        assertEquals("едете", after("ru","вы","уже","ед"))
        assertEquals("comprenons", after("fr","nous","ne","com"))
        assertEquals("partir", after("fr","elles","vont","par"))
        assertEquals("hilfst", after("de","du","oft","hil"))
        assertEquals("helfen", after("de","wir","können","hel"))
        assertEquals("смотрят", after("ru","они","уже","смот"))
        assertEquals("учиться", after("ru","вы","будете","учи"))
        assertEquals("prendre", after("fr","nous","allons","pr"))
        assertEquals("travailler", after("fr","je","vais","trav"))
        assertEquals("bahn", after("de","mit","der","ba"))
        assertEquals("schule", after("de","in","der","sch"))
        assertEquals("школу", after("ru","в","новую","шк"))
        assertEquals("школе", after("ru","в","новой","шк"))
        assertEquals("parlons", after("fr", "nous", "ne", "par"))
        assertEquals("savoir", after("fr", "je", "voudrais", "sa"))
        assertEquals("fährst", after("de", "du", "heute", "fä"))
        assertEquals("arbeiten", InflectedCompletion.rank("de","heute","arb",listOf("arbeiten"),"du").first())
        assertEquals("говорят", after("ru","они","не","гов"))
        assertEquals("купить", after("ru","я","хочу","ку"))
        assertEquals("prenons", rank("fr","nous","pre",emptyList()).first())
        assertEquals("vient", rank("fr","on","vie",emptyList()).first())
        assertEquals("compris", rank("fr","avez","com",emptyList()).first())
        assertEquals("fährst", rank("de","du","fä",emptyList()).first())
        assertEquals("nimmt", rank("de","sie","ni",emptyList()).first())
        assertEquals("nehmen", rank("de","Sie","ne",emptyList()).first())
        assertEquals("geschrieben", rank("de","habe","gesch",emptyList()).first())
        assertEquals("пишут", rank("ru","они","пи",emptyList()).first())
        assertEquals("читать", rank("ru","будем","чи",emptyList()).first())
        assertEquals("parlons", rank("fr","nous","par",listOf("parle")).first())
        assertEquals("parlez", rank("fr","vous","par",listOf("parle")).first())
        assertEquals("gehst", rank("de","du","geh",listOf("gehen")).first())
        assertEquals("gehen", rank("de","wir","geh",listOf("gehst")).first())
        assertEquals("говорим", rank("ru","мы","гов",listOf("говорю")).first())
        assertEquals("говорят", rank("ru","они","гов",listOf("говорю")).first())
        assertEquals("journée", rank("fr","bonne","jo",emptyList()).first())
        assertEquals("вечер", rank("ru","добрый","ве",emptyList()).first())
        assertEquals(listOf("hallo"),rank("de","","hal",listOf("hallo","hallo")))
    }
}
