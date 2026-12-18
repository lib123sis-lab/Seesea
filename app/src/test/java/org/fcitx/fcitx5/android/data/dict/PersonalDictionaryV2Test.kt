// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.dict

import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import org.fcitx.fcitx5.android.ui.main.settings.PersonalPhraseEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalDictionaryV2Test {
    private class Storage : UserDictStorage {
        var saved: String? = null
        var fail = false
        override fun read() = saved
        override fun write(payload: String) {
            if (fail) throw java.io.IOException("simulated")
            saved = payload
        }
    }

    @Test fun renameTouchesOnePronunciationAndDoesNotOverwriteAnother() {
        val storage = Storage()
        val store = UserDictStore(storage)
        store.add("行", "hang", 30).getOrThrow()
        store.add("行", "xing", 90).getOrThrow()
        val old = UserDictKey.of("行", "hang")
        assertTrue(runCatching { store.replacePair(old, false, "行", "xing", 10) }.isFailure)
        store.replacePair(old, false, "银行", "YINHANG", 70)
        val after = UserDictStore(storage)
        assertEquals(2, after.size())
        assertEquals(70, after.find("银行", "yinhang")?.weight)
        assertEquals(90, after.find("行", "xing")?.weight)
    }

    @Test fun failurePreservesOldPairInMemoryAndOnDisk() {
        val storage = Storage()
        val store = UserDictStore(storage)
        store.add("南看海", "nkh", 15).getOrThrow()
        val before = store.entries()
        storage.fail = true
        assertTrue(runCatching {
            store.replacePair(UserDictKey.of("南看海", "nkh"), false, "南看海", "nankanhai", 42)
        }.isFailure)
        assertTrue(runCatching { store.remove("南看海", "nkh") }.isFailure)
        assertEquals(before, store.entries())
        assertEquals(before, UserDictStore(storage).entries())
    }

    @Test fun assigningFirstPreservesOtherCodesAndDisabledRows() {
        val original = listOf(
            PinyinCustomPhrase("nkh", 1, "难看好"),
            PinyinCustomPhrase("nkh", 7, "另一条"),
            PinyinCustomPhrase("nkh", -1, "已停用"),
            PinyinCustomPhrase("nankanhai", 1, "南看海")
        )
        val after = PersonalPhraseEditor.plan(original, null, "南看海", "nkh", true)
        assertEquals(original.drop(1), after.drop(1).dropLast(1))
        assertEquals(2, after.first().order)
        assertEquals(PinyinCustomPhrase("nkh", 1, "南看海"), after.last())
        val row = PersonalDictionaryRepository.Row("南看海", "nkh", 10, false, 0.0, phraseOrder = 1)
        assertEquals(after.dropLast(1), PersonalPhraseEditor.plan(after, row, null, "", false))
        assertTrue(runCatching { PersonalPhraseEditor.plan(original, row, null, "", false) }.isFailure)
    }
}
