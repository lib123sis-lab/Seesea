/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * The keyboard reads strings from the input method service, whose resources follow the system
 * locale. Deciding "am I Simplified or Traditional?" from the app locale alone is not enough: a
 * locale without a region (`zh`, `zh-Hans`) has to become `zh-CN`, otherwise Android may resolve
 * `values-zh-rTW` on a Traditional Chinese system.
 */
class LocalesTest {

    private fun canonical(tag: String): String =
        Locales.canonicalAppLocale(Locale.forLanguageTag(tag)).toLanguageTag()

    @Test
    fun plainChineseIsSimplified() {
        assertEquals("zh-CN", canonical("zh"))
    }

    @Test
    fun simplifiedScriptIsSimplified() {
        assertEquals("zh-CN", canonical("zh-Hans"))
    }

    @Test
    fun mainlandRegionIsSimplified() {
        assertEquals("zh-CN", canonical("zh-CN"))
    }

    @Test
    fun taiwanStaysTraditional() {
        assertEquals("zh-TW", canonical("zh-TW"))
    }

    @Test
    fun traditionalScriptStaysTraditional() {
        assertEquals("zh-TW", canonical("zh-Hant"))
    }

    @Test
    fun hongKongAndMacauStayTraditional() {
        assertEquals("zh-TW", canonical("zh-HK"))
        assertEquals("zh-TW", canonical("zh-MO"))
    }

    @Test
    fun otherLanguagesAreUntouched() {
        val en = Locale.forLanguageTag("en")
        assertEquals(en, Locales.canonicalAppLocale(en))
        val ja = Locale.forLanguageTag("ja-JP")
        assertEquals(ja, Locales.canonicalAppLocale(ja))
    }

    private fun chain(vararg tags: String): String =
        Locales.fcitxLocaleChain(tags.map { Locale.forLanguageTag(it) })

    @Test
    fun plainChineseFallsBackToSimplifiedForFcitx() {
        assertEquals("zh_CN:zh", chain("zh"))
        assertEquals("zh_CN:zh", chain("zh-Hans"))
    }

    @Test
    fun simplifiedScriptWithForeignRegionFallsBackToZhCn() {
        assertEquals("zh_SG:zh_CN:zh", chain("zh-Hans-SG"))
    }

    @Test
    fun traditionalScriptWithForeignRegionFallsBackToZhTw() {
        assertEquals("zh_HK:zh_TW:zh", chain("zh-Hant-HK"))
        assertEquals("zh_MO:zh_TW:zh", chain("zh-Hant-MO"))
    }

    @Test
    fun canonicalRegionsNeedNoFallback() {
        assertEquals("zh_CN:zh", chain("zh-CN"))
        assertEquals("zh_TW:zh", chain("zh-TW"))
    }

    @Test
    fun englishKeepsTheChainShort() {
        assertEquals("en", chain("en"))
        assertEquals("en_US:en", chain("en-US"))
    }
}
