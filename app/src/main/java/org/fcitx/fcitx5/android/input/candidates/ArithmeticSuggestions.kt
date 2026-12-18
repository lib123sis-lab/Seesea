/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * G58：纯算式（`12*3`、`(1+2)*3`）→ 一枚结果候选 chip。
 *
 * 只认「ASCII 四则运算 + 括号 + 小数 + 一元负号」这一种形状，规则全部可解释：
 *
 * - 字符白名单：trim 之后只允许 `0-9 . + - * / ( )` 和空格，出现字母、中文、逗号、
 *   `%`、`^` 等任何别的字符直接给 null。这样 `12月3`、`1,200+3` 不会被误读。
 * - 至少一个运算符：纯数字是
 *   [org.fcitx.fcitx5.android.input.candidates.horizontal.CandidateFormatSuggestions] 数字分组
 *   的地盘（`1234 5678`），本通道不重复给 chip。
 * - 长度上限 [MAX_LENGTH]：再长就不是「随手一算」，也挡住了递归下降的异常输入。
 * - 自写递归下降（表达式 → 项 → 因子 → 一元），**不引入脚本引擎**：`ScriptEngine`/`eval`
 *   在输入法里既慢又不可控，而且 Android 上根本不可用。
 * - 除零返回 null（不返回 `Infinity`，也没有「除以 0」这种可上屏的文案）。
 * - 结果格式化：整数不带小数点，最多 [MAX_DECIMALS] 位小数（HALF_UP 四舍五入）并去掉
 *   尾随 0；`12*3` → `36`、`10/4` → `2.5`、`10/3` → `0.333333`。
 * - 结果与输入字面完全相同时不出 chip（`-5` → `-5`、`(3)` → `3` 中的前者），否则候选条上
 *   会出现一枚和正在输入的内容一模一样的「结果」，纯噪声。
 *
 * 用 [BigDecimal] 而不是 [Double]：`0.1+0.2` 要得到 `0.3` 而不是
 * `0.30000000000000004`，`10/3` 的 6 位小数也应该来自十进制除法而不是二进制误差。
 *
 * ## G58-接线
 *
 * 26 键候选条的组装在
 * `app/src/main/java/org/fcitx/fcitx5/android/input/candidates/horizontal/HorizontalCandidateComponent.kt`
 * 的 `enhanceWithAux`：G57 的 `UnitConversionSuggestions.suggest(...)` 之后、G84 号码补全
 * 之前调用本对象的 [evaluate]，命中时用 `CandidateChipType.FORMAT` append 一条（与日期/时间
 * 格式化 chip 同组、同 `ƒ` 前缀，数量天然是 1）。
 *
 * 关于「排在单位换算之后、日期时间之前」：现有代码里 `CandidateFormatSuggestions` 的
 * 日期/时间 chip 先于单位换算 append，本通道落在单位换算之后。二者不会同时命中——日期/时间
 * 的形状是纯数字（8 位/4 位），本通道要求至少一个运算符字符——所以条内相对顺序不可观测，
 * 不需要为这句话去重排已有的日期/时间块（那属于候选条重构，G58 明确不做）。
 */
internal object ArithmeticSuggestions {

    /** 输入上限（trim 后的字符数，含内部空格）。超过就当不是算式。 */
    const val MAX_LENGTH = 40

    /** 结果最多保留的小数位数，超出按 HALF_UP 四舍五入。 */
    const val MAX_DECIMALS = 6

    /** 除法不能整除时的中间精度；远大于 [MAX_DECIMALS]，留出连续运算的余量。 */
    private const val DIVISION_PRECISION = 30

    private const val ALLOWED_CHARS = "0123456789.+-*/() "

    /**
     * @param raw 当前 preedit / 候选条传入的原始串，如 `"12*3"`、`" (1+2) * 3 "`。
     * @return 结果文本（`36`、`-2.5`、`0.333333`），不合法或纯数字时 null。
     */
    fun evaluate(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty() || text.length > MAX_LENGTH) return null
        if (text.any { it !in ALLOWED_CHARS }) return null
        // 纯数字（含 `12.5`）不处理：那是数字分组/数量换算的通道，见类注释。
        if (text.none { it == '+' || it == '-' || it == '*' || it == '/' }) return null

        // 空格只在白名单里合法，算式本身不关心它们（`1 + 2` 与 `1+2` 等价）。
        val compact = text.replace(" ", "")
        val value = Parser(compact).parse() ?: return null
        val result = format(value)
        // 退化算式（`-5`、`+` 号缺失的 `1`）结果与输入一字不差时不上 chip。
        if (result == compact) return null
        return result
    }

    /** `36.000` → `36`；`2.500000` → `2.5`；`0.333333333` → `0.333333`。 */
    private fun format(value: BigDecimal): String {
        if (value.signum() == 0) return "0"
        return value
            .setScale(MAX_DECIMALS, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString()
    }

    /**
     * 递归下降解析器：
     *
     * ```
     * expression := term (('+' | '-') term)*
     * term       := unary (('*' | '/') unary)*
     * unary      := '-' unary | primary        // 只支持一元负号，`++`/`+-` 里的加号不合法
     * primary    := '(' expression ')' | number
     * number     := [0-9]* ('.' [0-9]*)?       // 至少一位数字
     * ```
     *
     * 任何一步失败都返回 null，并让调用链整体返回 null（不做部分求值）。
     */
    private class Parser(private val source: String) {

        private var pos = 0

        fun parse(): BigDecimal? {
            val value = expression() ?: return null
            // 有剩余字符说明括号不闭合或多写了运算符，整条不合法。
            return if (pos == source.length) value else null
        }

        private fun peek(ch: Char): Boolean = pos < source.length && source[pos] == ch

        private fun expression(): BigDecimal? {
            var value = term() ?: return null
            while (pos < source.length) {
                when {
                    peek('+') -> {
                        pos++
                        value = value.add(term() ?: return null)
                    }

                    peek('-') -> {
                        pos++
                        value = value.subtract(term() ?: return null)
                    }

                    else -> return value
                }
            }
            return value
        }

        private fun term(): BigDecimal? {
            var value = unary() ?: return null
            while (pos < source.length) {
                when {
                    peek('*') -> {
                        pos++
                        value = value.multiply(unary() ?: return null)
                    }

                    peek('/') -> {
                        pos++
                        val divisor = unary() ?: return null
                        // `x/0` 没有可上屏的结果：不返回 Infinity，也不返回「∞」。
                        if (divisor.signum() == 0) return null
                        value = divide(value, divisor)
                    }

                    else -> return value
                }
            }
            return value
        }

        private fun unary(): BigDecimal? = when {
            peek('-') -> {
                pos++
                unary()?.negate()
            }
            // 一元正号不支持：需求只给了负号，`1++2` 必须判非法而不是算成 3。
            peek('+') -> null
            else -> primary()
        }

        private fun primary(): BigDecimal? {
            if (peek('(')) {
                pos++
                val inner = expression() ?: return null
                if (!peek(')')) return null
                pos++
                return inner
            }
            return number()
        }

        private fun number(): BigDecimal? {
            val start = pos
            while (pos < source.length && isAsciiDigit(source[pos])) pos++
            val intDigits = pos - start
            var fracDigits = 0
            if (pos < source.length && source[pos] == '.') {
                pos++
                val fracStart = pos
                while (pos < source.length && isAsciiDigit(source[pos])) pos++
                fracDigits = pos - fracStart
            }
            // `.` 单独出现、`()` 里什么都没有，都不构成数字。
            if (intDigits == 0 && fracDigits == 0) return null
            var token = source.substring(start, pos)
            // BigDecimal 不接受 `.5` / `1.` 这两种写法，补齐前后 0 再解析。
            if (token.startsWith(".")) token = "0$token"
            if (token.endsWith(".")) token = "${token}0"
            return token.toBigDecimal()
        }

        /**
         * 能整除就精确除（`10/4` → `2.5`），除不尽才退到 [DIVISION_PRECISION] 位精度。
         * 直接固定精度会把 `123456789012345678901234567890/1` 截成 30 位。
         */
        private fun divide(dividend: BigDecimal, divisor: BigDecimal): BigDecimal =
            try {
                dividend.divide(divisor)
            } catch (_: ArithmeticException) {
                dividend.divide(divisor, MathContext(DIVISION_PRECISION, RoundingMode.HALF_UP))
            }

        private fun isAsciiDigit(ch: Char): Boolean = ch in '0'..'9'
    }
}
