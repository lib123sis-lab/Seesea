/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * 九键左栏第一行要显示的「字面字母」。
 *
 * 九键把 `xs`、`zp`、`wq` 都按成同一串 `97`，键盘端没有可靠信息区分三者，所以字面字母只能是
 * 一个**按词频推出来的最佳猜测**：拼音里每个按键的字母并不等概率，`z`/`zh`、`s`/`sh`、`x`、
 * `h` 这些声母占了绝大多数音节，而 `w`、`p`、`k` 明显少。下面每键的字母序就是按常用拼音声母
 * 的频次排的，取第一个字母当字面值——`97` 因此稳定得到 `xs`，`82`（tu/vu）得到 `tv`。
 *
 * 这行只是提示，不参与排序；真正的候选仍然由 DP 切分决定（左栏第二行就是 DP 的读音）。
 *
 * 唯一例外是**整串按在同一个键上**（`999`、`888`、`444`）：这时候不存在「到底按的是哪个声母」
 * 的问题——用户连着三次按同一个键，只可能是在重复同一个字/音节，字面字母就该是标准 T9 的
 * 那个键位字母（`9` → `w`，于是 `999` 是 `www`）。按字频猜会得到 `xxx`，和用户手指按的东西
 * 完全对不上（用户反馈 ②：九键打 www 左栏没有 www）。
 */
internal object NineKeyLiteralLetters {

    /**
     * 键位字母按拼音声母词频排序（`2`→abc 取 a；`7`→pqrs 取 s；`9`→wxyz 取 x）。
     *
     * 依据：t9 词库里以 z、s、x、h、j 开头的音节远多于以 w、p、k 开头的，所以每键的首字母就是
     * 该键最常见的那个字母。
     */
    private val KEY_LETTERS = mapOf(
        '2' to "abc",
        '3' to "def",
        '4' to "ghi",
        '5' to "jkl",
        '6' to "mno",
        '7' to "sqrp",
        '8' to "tuv",
        '9' to "xzwy",
    )

    /**
     * 标准 T9 字母表里每键的**第一个**字母（`9` → `w`）。
     *
     * 只用于「整串同一个键」的字面还原与叠词查询，不影响 [lettersFor] 对混排输入的字频猜测。
     */
    private val STANDARD_LETTERS = mapOf(
        '2' to 'a',
        '3' to 'd',
        '4' to 'g',
        '5' to 'j',
        '6' to 'm',
        '7' to 'p',
        '8' to 't',
        '9' to 'w',
    )

    /**
     * 重复同一个音节 N 次时，标准 T9 首字母对应的那个字母串的拼音音节。
     *
     * `www` 想说的就是「呜」连打三次，而「呜」的全拼是 `wu`（`989898` 在 t9-full 里正是
     * 呜呜呜），所以这里需要 9 键首字母 `w` 到音节 `wu` 的还原；`x`→`xi`、`y`→`yu` 同理，
     * 零声母的 `a`/`o`/`e` 直接用字母本身。
     */
    private val REPEATED_SYLLABLES = mapOf(
        'a' to "a",
        'd' to "de",
        'e' to "e",
        'g' to "ge",
        'j' to "ji",
        'm' to "m",
        'n' to "n",
        'o' to "o",
        'p' to "pi",
        's' to "si",
        't' to "ti",
        'w' to "wu",
        'x' to "xi",
        'y' to "yu",
        'z' to "zi",
    )

    /** 某个按键最常见的字母；不是 2–9 的键返回 null。 */
    fun topLetter(digit: Char): Char? = KEY_LETTERS[digit]?.firstOrNull()

    /**
     * 整串都是同一个键时的标准字面字母（`999` → `www`）；不是同键串时返回 null。
     *
     * 两位以上才成立：单键一位时谈「重复」没有意义，仍按字频走。
     */
    fun repeatedRun(digits: String): String? {
        if (digits.length < 2) return null
        if (digits.any { it != digits[0] }) return null
        val letter = STANDARD_LETTERS[digits[0]] ?: return null
        return letter.toString().repeat(digits.length)
    }

    /**
     * 整串输入的字面字母（每键一个字母）。含 `1`/`0` 这类非拼音键时返回 null——那时谈「读音」
     * 没有意义，左栏也不该显示字母。
     */
    fun lettersFor(digits: String): String? {
        if (digits.isEmpty()) return null
        repeatedRun(digits)?.let { return it }
        val out = StringBuilder(digits.length)
        for (c in digits) {
            out.append(topLetter(c) ?: return null)
        }
        return out.toString()
    }

    /**
     * 同一个音节重复 N 次、且词库里真的存在的叠词（`999` → 呜呜呜）。
     *
     * 「呜呜呜」在 t9-full 里是 `989898=呜呜呜`：三个「呜」的全拼 `wu'wu'wu`，而不是 `999` 的
     * 按键串。所以按 `www` 直接查词表只会得到「下周一」这类 999 缩略词，叠词必须靠这条
     * 「同一音节重复」的规则从全拼表里捡回来。词库没有对应叠词时返回空表，调用方原样退回。
     *
     * 只对「整串同一个键」生效，不会影响 `7494264` 这类正常多音节输入。
     */
    fun reduplicatedWords(digits: String, full: NineKeyFull): List<String> {
        val run = repeatedRun(digits) ?: return emptyList()
        val syllable = REPEATED_SYLLABLES[run[0]] ?: return emptyList()
        val syllableDigits = runCatching { NineKeyCandidateRules.encodeDigits(syllable) }
            .getOrNull()
            ?.trim()
            .orEmpty()
        if (syllableDigits.isEmpty() || syllableDigits.any { it !in '2'..'9' }) return emptyList()
        val code = syllableDigits.repeat(run.length)
        val words = ArrayList<String>(4)
        runCatching { full.appendExact(code, words, max = 24) }
        return words.map(String::trim)
            .filter { word -> word.length == run.length && word.all { it == word[0] } }
            .distinct()
    }
}
