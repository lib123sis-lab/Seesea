/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * G58 算术候选的规则与边界。每个用例对应需求里的一条「给 / 不给」，解析器或格式化一改就红。
 */
class ArithmeticSuggestionsTest {

    private fun eval(input: String): String? = ArithmeticSuggestions.evaluate(input)

    // ---------- 四则运算：给 ----------

    @Test
    fun simpleMultiplication() {
        assertEquals("36", eval("12*3"))
    }

    @Test
    fun multiplicationBindsTighterThanAddition() {
        assertEquals("7", eval("1+2*3"))
        assertEquals("2", eval("8-2*3"))
        assertEquals("26", eval("2*3+4*5"))
    }

    @Test
    fun parenthesesWin() {
        assertEquals("9", eval("(1+2)*3"))
        assertEquals("21", eval("((1+2)*(3+4))"))
    }

    @Test
    fun divisionKeepsExactDecimals() {
        assertEquals("2.5", eval("10/4"))
        assertEquals("0.25", eval("1.0/4"))
    }

    @Test
    fun repeatingDivisionIsRoundedToSixDecimals() {
        // 需求原文的例子写作 `10/3=0.333333`，但 10/3 实际是 3.333333；按真实算术断言，
        // 1/3 才是那个 0.333333 的例子。
        assertEquals("0.333333", eval("1/3"))
        assertEquals("0.666667", eval("2/3"))
        assertEquals("3.333333", eval("10/3"))
    }

    @Test
    fun leftAssociativityIsPreserved() {
        assertEquals("2", eval("8/2/2"))
        assertEquals("-4", eval("1-2-3"))
        assertEquals("1", eval("6/3/2"))
    }

    @Test
    fun unaryMinusAtTheStart() {
        assertEquals("2", eval("-3+5"))
        assertEquals("-8", eval("-2*4"))
    }

    @Test
    fun unaryMinusAfterOperator() {
        assertEquals("-6", eval("2*-3"))
        assertEquals("-2.5", eval("10/-4"))
        assertEquals("3", eval("1--2"))
    }

    @Test
    fun decimalArithmeticAvoidsBinaryFloatNoise() {
        // Double 会给出 0.30000000000000004。
        assertEquals("0.3", eval("0.1+0.2"))
    }

    @Test
    fun integerResultCarriesNoDecimalPoint() {
        assertEquals("2", eval("4/2"))
        assertEquals("5", eval("2*2.5"))
        assertEquals("1000000000000", eval("1000000*1000000"))
    }

    @Test
    fun trailingZerosAreStripped() {
        assertEquals("3", eval("1.50+1.50"))
        assertEquals("1.5", eval("0.75*2"))
    }

    @Test
    fun leadingDotNumberIsSupported() {
        assertEquals("1", eval(".5+.5"))
    }

    @Test
    fun spacesInsideExpressionAreIgnored() {
        assertEquals("36", eval(" 12 * 3 "))
        assertEquals("9", eval("( 1 + 2 ) * 3"))
    }

    @Test
    fun exactlyMaxLengthIsStillEvaluated() {
        // "10" + 19 个 "*1" = 40 个字符。
        val input = "10" + "*1".repeat(19)
        assertEquals(ArithmeticSuggestions.MAX_LENGTH, input.length)
        assertEquals("10", eval(input))
    }

    // ---------- 不合法 / 不给 ----------

    @Test
    fun divisionByZeroIsRejected() {
        assertNull(eval("1/0"))
        assertNull(eval("0/0"))
        assertNull(eval("5/(2-2)"))
    }

    @Test
    fun emptyInputIsRejected() {
        assertNull(eval(""))
        assertNull(eval("   "))
    }

    @Test
    fun plainNumberIsNotArithmetic() {
        // 纯数字是数字分组/数量换算的地盘，这里不抢。
        assertNull(eval("123"))
        assertNull(eval("12.5"))
        assertNull(eval("0"))
    }

    @Test
    fun degenerateExpressionWithSameResultIsRejected() {
        // `-5` 的结果就是 `-5`，再给一枚同字 chip 纯属噪声。
        assertNull(eval("-5"))
    }

    @Test
    fun lettersAreRejected() {
        assertNull(eval("12a+3"))
        assertNull(eval("sin(1)"))
        assertNull(eval("1e3+1"))
    }

    @Test
    fun chineseAndOtherPunctuationAreRejected() {
        assertNull(eval("12乘3"))
        assertNull(eval("1,200+3"))
        assertNull(eval("3%2"))
        assertNull(eval("2^3"))
    }

    @Test
    fun tooLongInputIsRejected() {
        val input = "1" + "+1".repeat(20) // 41 个字符
        assertEquals(ArithmeticSuggestions.MAX_LENGTH + 1, input.length)
        assertNull(eval(input))
    }

    @Test
    fun unclosedParenthesisIsRejected() {
        assertNull(eval("(1+2"))
        assertNull(eval("(1+2))"))
        assertNull(eval("1+2)"))
    }

    @Test
    fun doubleOperatorIsRejected() {
        // 只支持一元负号，`++` 里的加号不能当一元正号。
        assertNull(eval("1++2"))
        assertNull(eval("1+*2"))
        assertNull(eval("12*"))
        assertNull(eval("*12"))
    }

    @Test
    fun malformedNumberIsRejected() {
        assertNull(eval("1..2+1"))
        assertNull(eval(".+1"))
        assertNull(eval("()+1"))
    }
}
