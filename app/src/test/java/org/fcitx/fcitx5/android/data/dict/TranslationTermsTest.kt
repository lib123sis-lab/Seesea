// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationTermsTest {
    private class Storage : UserDictStorage {
        var json = """{"version":1,"entries":[{"word":"南看海","code":"nkh","weight":17}]}"""
        var fail = false
        override fun read() = json
        override fun write(payload: String) {
            if (fail) throw java.io.IOException()
            json = payload
        }
    }

    @Test fun upgradeEditWeightAndRemoveOnlyOneReading() {
        val storage = Storage()
        val store = UserDictStore(storage)
        val key = UserDictKey.of("南看海", "nkh")
        assertEquals("", store.find("南看海")?.translation)
        store.add("南看海", "nankanhai", 10, "Penguin").getOrThrow()
        store.replacePair(key, false, "南看海", "nkh", 17, " Nankanhai ")
        store.updateWeight("南看海", "nkh", 80).getOrThrow()
        val reloaded = UserDictStore(storage)
        assertEquals(80, reloaded.find("南看海", "nkh")?.weight)
        assertEquals(listOf("南看海" to "Nankanhai"),
            TranslationTerms.match(reloaded.translationEntries(), "你好南看海"))
        reloaded.replacePair(key, false, "南看海", "nkh", 80, "")
        assertEquals("", UserDictStore(storage).find("南看海", "nkh")?.translation)
        reloaded.remove("南看海", "nkh")
        assertEquals("Penguin", UserDictStore(storage).translationEntries().single().translation)
    }

    @Test fun phraseAliasSurvivesOrdinaryChangesAndFailedRename() {
        val storage = Storage()
        val store = UserDictStore(storage)
        val key = UserDictKey.of("三、二、一", "sey")
        store.changePhraseTranslation(null, key, "Three, two, one")
        store.importEntries(listOf(UserDictEntry("今天", "jt", 9, "today")))
        store.clear()
        storage.fail = true
        assertTrue(runCatching {
            store.changePhraseTranslation(key, UserDictKey.of("二、一", "ey"), "Two, one")
        }.isFailure)
        assertEquals(mapOf(key to "Three, two, one"), store.phraseTranslations())
        assertEquals(store.phraseTranslations(), UserDictStore(storage).phraseTranslations())
        storage.fail = false
        store.changePhraseTranslation(key, key, "")
        assertTrue(UserDictStore(storage).translationEntries().isEmpty())
    }

    @Test fun longestFirstNoDuplicateNoUnrelatedNoEmbeddedEnglish() {
        val terms = listOf(UserDictEntry("海", translation = "Sea"),
            UserDictEntry("南看海", translation = "Nankanhai"),
            UserDictEntry("cat", translation = "猫"),
            UserDictEntry("南", translation = "South"),
            UserDictEntry("A", translation = "unrelated"))
        assertEquals(listOf("南看海" to "Nankanhai", "海" to "Sea"),
            TranslationTerms.match(terms, "南看海去看海，南看海在看catalog"))
        assertEquals(listOf("cat" to "猫"), TranslationTerms.match(terms, "一只cat！"))
    }

    @Test fun limitHintsAndRejectControlTokens() {
        assertEquals("", TranslationTerms.normalize("x\ny"))
        assertEquals("", TranslationTerms.normalize("<|extra_0|>"))
        assertEquals("", TranslationTerms.normalize("a".repeat(65)))
        val words = ('a'..'z').map { UserDictEntry("$it", translation = "letter") }
        assertEquals(8, TranslationTerms.match(words, words.joinToString(" ") { it.word }).size)
    }
}
