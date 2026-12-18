// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.voice

import org.fcitx.fcitx5.android.input.voice.AccentLexicon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentLexiconTest {
    @Test fun hunanMishearingBecomesTheStandardWord() {
        assertEquals("我想坐飞机去湖南", AccentLexicon.boost("我想坐灰机去湖兰"))
    }

    @Test fun repairKeepsTheLengthSoConfidenceEvidenceStillLinesUp() {
        assertEquals("他坐了灰机".length, AccentLexicon.boost("他坐了灰机").length)
    }

    @Test fun ordinaryTextIsUntouched() {
        val text = "今天下午三点开会，记得带电脑。"
        assertEquals(text, AccentLexicon.boost(text))
    }

    @Test fun boostIsIdempotent() {
        val once = AccentLexicon.boost("他坐了灰机")
        assertEquals(once, AccentLexicon.boost(once))
    }

    @Test fun dialectCharactersStayProtectedFromCorrection() {
        assertTrue(AccentLexicon.ProtectedCharacters.contains("侬"))
        assertTrue(AccentLexicon.ProtectedCharacters.contains("娒"))
        assertTrue(AccentLexicon.ProtectedCharacters.contains("呷"))
        assertFalse(AccentLexicon.ProtectedCharacters.contains("今天"))
    }

    @Test fun everyAccentCarriesAtLeastTwoHundredUniqueWords() {
        assertEquals(
            listOf("wenzhou", "jinhua", "shaoxing", "hangzhou", "hunan", "minnan", "taiwanese", "jianghuai", "hakka"),
            AccentLexicon.All.map { it.id }
        )
        AccentLexicon.All.forEach { accent ->
            val unique = accent.words.toSet()
            assertTrue("${accent.label} only has ${unique.size} words", unique.size >= 200)
            assertEquals("${accent.label} repeats a word", unique.size, accent.words.size)
        }
        assertTrue(AccentLexicon.All.all { it.label.isNotBlank() })
    }

    @Test fun repairsStayEqualLengthAndMinimal() {
        assertTrue(AccentLexicon.All.flatMap { it.repairs }.all { it.first.length == it.second.length && it.first.length >= 2 })
        assertTrue(AccentLexicon.All.flatMap { it.guarded }.all { it.isNotEmpty() })
    }
}
