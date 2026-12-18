/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NineKeyLiteralLettersTest {

    @Test
    fun xsComesOutOfNineSeven() {
        // 用户报的用例：按 9 再按 7，字面字母要得到 xs。
        assertEquals("xs", NineKeyLiteralLetters.lettersFor("97"))
    }

    @Test
    fun everyPinyinKeyHasALetter() {
        for (d in '2'..'9') {
            assertEquals("$d", 1, NineKeyLiteralLetters.lettersFor(d.toString())?.length)
        }
    }

    @Test
    fun digitsWithoutLettersGiveNothing() {
        assertNull(NineKeyLiteralLetters.lettersFor("190"))
        assertNull(NineKeyLiteralLetters.lettersFor(""))
    }

    @Test
    fun firstLetterIsTheMostFrequentOneForThatKey() {
        assertEquals('s', NineKeyLiteralLetters.topLetter('7'))
        assertEquals('x', NineKeyLiteralLetters.topLetter('9'))
        assertEquals('a', NineKeyLiteralLetters.topLetter('2'))
    }
}
