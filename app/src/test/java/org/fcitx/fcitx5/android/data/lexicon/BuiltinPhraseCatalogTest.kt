// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BuiltinPhraseCatalogTest {

    private fun p(key: String, order: Int, value: String) = PinyinCustomPhrase(key, order, value)

    private fun asset(path: String): File {
        val candidates = listOf(
            File("src/main/assets/$path"),
            File("app/src/main/assets/$path")
        )
        return candidates.firstOrNull { it.exists() } ?: error("asset not found: $path")
    }

    /** The engine file a fresh install ends up with: exactly the shipped system block. */
    private fun builtinFile(): List<PinyinCustomPhrase> =
        BuiltinPhraseCatalog.phrases.map { p(it.key, it.order, it.value) }

    @Test
    fun factoryVisibleListIsEmpty() {
        assertTrue(BuiltinPhraseCatalog.visible(builtinFile()).isEmpty())
        assertTrue(BuiltinPhraseCatalog.visible(emptyList()).isEmpty())
    }

    @Test
    fun visibleKeepsUserRowsOnly() {
        val user = p("aaa", 1, "阿阿阿")
        val mixed = builtinFile() + user
        assertEquals(listOf(user), BuiltinPhraseCatalog.visible(mixed))
    }

    @Test
    fun disabledUserRowStaysVisible() {
        val user = p("aaa", -1, "停用的")
        assertEquals(listOf(user), BuiltinPhraseCatalog.visible(listOf(user)))
    }

    @Test
    fun clearAllStillWritesEveryBuiltinRow() {
        val payload = BuiltinPhraseCatalog.compose(emptyList())
        assertEquals(BuiltinPhraseCatalog.phrases.size, payload.size)
        assertTrue(payload.any { it.key == "xs" && it.value == "🤣" && it.order == 2 })
    }

    @Test
    fun composeDoesNotDuplicateABuiltinRow() {
        val payload = BuiltinPhraseCatalog.compose(listOf(p("xs", 2, "🤣")))
        assertEquals(BuiltinPhraseCatalog.phrases.size, payload.size)
    }

    @Test
    fun composeKeepsAUserOverrideOfABuiltinKey() {
        val override = p("xs", 1, "笑死")
        val payload = BuiltinPhraseCatalog.compose(listOf(override))
        assertEquals(override, payload.last())
        assertTrue(payload.any { it.key == "xs" && it.value == "🤣" && it.order == 2 })
    }

    @Test
    fun xsLandsOnTheSecondCandidateSeat() {
        val candidates = BuiltinPhraseCatalog.candidatesFor(
            "xs", listOf("笑死", "消失", "想说")
        )
        assertEquals(listOf("笑死", "🤣", "消失", "想说"), candidates)
        assertEquals(1, candidates.indexOf("🤣"))
        assertEquals("笑死", candidates.first())
    }

    @Test
    fun xsStaysSecondWhenOnlyOneEngineWordExists() {
        assertEquals(listOf("笑死", "🤣"), BuiltinPhraseCatalog.candidatesFor("xs", listOf("笑死")))
    }

    @Test
    fun codesWithoutABuiltinLeaveTheCandidatesUntouched() {
        val engine = listOf("北京", "背景")
        assertEquals(engine, BuiltinPhraseCatalog.candidatesFor("bj", engine))
        assertEquals(engine, BuiltinPhraseCatalog.candidatesFor("", engine))
    }

    @Test
    fun shippedAssetAgreesWithTheSecondSeatForTheSmiley() {
        val line = asset("usr/share/fcitx5/pinyin/customphrase")
            .useLines { lines -> lines.first { it.startsWith("xs,") } }
        assertEquals("xs,2=🤣", line.trim())
        assertEquals(2, BuiltinPhraseCatalog.orderOf("xs", "🤣"))
    }

    @Test
    fun editorHidesEverythingTheEngineFileStartsWith() {
        // kbky comes from the v043 migration; the abbreviations come from injection.
        assertTrue(BuiltinPhraseCatalog.isBuiltin(p("kbky", 1, "可不可以")))
        assertTrue(BuiltinPhraseCatalog.isBuiltin(p("xs", 2, "🤣")))
        assertTrue(BuiltinPhraseCatalog.isBuiltin(p("hxd", 1, "好兄弟")))
        assertFalse(BuiltinPhraseCatalog.isBuiltin(p("kbky", 1, "可以吧")))
    }
}
