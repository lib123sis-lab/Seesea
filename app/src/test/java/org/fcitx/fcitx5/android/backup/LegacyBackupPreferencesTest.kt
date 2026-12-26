// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.LegacyBackupPreferences
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CancellationException

class LegacyBackupPreferencesTest {
    @get:Rule val temp = TemporaryFolder()
    private fun decode(xml: String, allowed: Set<String>) = LegacyBackupPreferences.decode(xml.toByteArray(Charsets.UTF_8), allowed)
    @Test fun preservesActualAndroidTypesUnicodeAndEscapedText() {
        val result = decode("""<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>
            <boolean name="b" value="true"/><int name="i" value="42"/><long name="l" value="3000"/>
            <float name="f" value="1.25"/><string name="s"> 中文 &amp; &lt; &quot; </string>
            <set name="set"><string>翻译</string><string>剪贴板</string></set></map>""", setOf("b", "i", "l", "f", "s", "set"))
        assertEquals(true, result["b"]); assertEquals(42, result["i"]); assertEquals(3000L, result["l"])
        assertEquals(1.25f, result["f"]); assertEquals(" 中文 & < \" ", result["s"])
        assertEquals(setOf("翻译", "剪贴板"), result["set"])
    }
    @Test fun onlyExplicitlySelectedKeysLeaveTheLegacyReader() {
        val result = decode("""<map><string name="theme">南看海</string>
            <string name="api_key">synthetic-private-value</string><string name="identity">synthetic-identity</string>
            <string name="clipboard">synthetic-history</string></map>""", setOf("theme"))
        assertEquals(mapOf("theme" to "南看海"), result)
        assertFalse(result.toString().contains("synthetic"))
    }
    @Test fun rejectsDtdEntitiesAndProcessingInstructionsWithoutReadingExternalData() {
        val external = temp.newFile().apply { writeText("synthetic external content") }
        for (xml in listOf("""<!DOCTYPE map [<!ENTITY x SYSTEM "${external.toURI()}">]><map><string name="s">&x;</string></map>""",
            """<!DOCTYPE map SYSTEM "https://invalid.example/preferences.dtd"><map/>""",
            """<?read href="file:///nonexistent"?><map/>""")) {
            try { decode(xml, setOf("s")); fail("unsafe markup") }
            catch (e: IllegalArgumentException) { assertNull(e.cause); assertFalse(e.message!!.contains("nonexistent")) }
        }
    }
    @Test fun dropsUnusableValuesAndAmbiguousKeysButRejectsMalformedStructure() {
        for (xml in listOf("""<map><boolean name="k" value="yes"/></map>""",
            """<map><int name="k" value="2147483648"/></map>""", """<map><float name="k" value="NaN"/></map>""",
            """<map><string name="k">one</string><string name="k">two</string></map>""")) {
            val mixed = xml.replace("</map>", """<boolean name="keep" value="true"/></map>""")
            assertEquals(mapOf("keep" to true), decode(mixed, setOf("k", "keep")))
        }
        for (xml in listOf("""<map><set name="k"><string>a</string><string>a</string></set></map>""",
            """<map><set name="k"><set/></set></map>""", """<wrong/>""",
            """<map><string name="k"><child/></string></map>""")) {
            try { decode(xml, setOf("k")); fail("invalid legacy value") } catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun nullIsAbsentAndEmptyStringOrSetRemainRealValues() {
        assertEquals(mapOf("s" to "", "set" to emptySet<String>()), decode(
            """<map><null name="n"/><string name="s"/><set name="set"/></map>""", setOf("n", "s", "set")))
    }
    @Test fun rejectsMalformedUtf8OversizedDocumentsAndSelectedStrings() {
        for (bytes in listOf(byteArrayOf(0xc3.toByte(), 0x28), ByteArray(2 * 1024 * 1024 + 1))) {
            try { LegacyBackupPreferences.decode(bytes, setOf("k")); fail("invalid bytes") } catch (_: IllegalArgumentException) { }
        }
        try { decode("<map><string name=\"k\">${"x".repeat(65537)}</string></map>", setOf("k")); fail("too long") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun invalidPrivateValuesNeverAppearInErrors() {
        val result = decode("""<map><int name="k" value="synthetic-private-value"/></map>""", setOf("k"))
        assertTrue(result.isEmpty())
    }
    @Test fun cancellationRemainsCancellationAndDoesNotReturnPartialSettings() {
        var checks = 0
        try {
            LegacyBackupPreferences.decode("""<map><string name="k">test</string></map>""".toByteArray(), setOf("k")) {
                if (++checks == 3) throw CancellationException("synthetic cancellation")
            }
            fail("expected cancellation")
        } catch (_: CancellationException) { assertEquals(3, checks) }
    }
    @Test fun selectedStringContentIsNotClassifiedOrFiltered() {
        assertEquals(mapOf("literal" to "password 验证码 123456"), decode(
            """<map><string name="literal">password 验证码 123456</string></map>""", setOf("literal")))
    }
}
