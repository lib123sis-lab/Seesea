// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

/** Conservative output checks, not a semantic equivalence test. */
internal object HyRewrite {
    private val protectedText = Regex(
        """https?://[a-zA-Z0-9/?#&=%._~:+-]*[a-zA-Z0-9/#=_~+-]|[\w.+-]+@[\w.-]+\.[a-zA-Z]+""" +
            """|[+-]?\p{Nd}+(?:[.,:/]\p{Nd}+)*(?:[%％]|[百千万亿]+(?:美元|元|块|人)?|美元|元|块|公斤|千克|毫克|克|公里|千米|厘米|毫米|米|毫升|升|小时|分钟|秒|年|月|日|号|点|分)?""" +
            """|[零〇一二两三四五六七八九十百千万亿]+(?:点[零〇一二三四五六七八九]+)?(?:美元|元|块|年|月|日|号|点|分钟|分|秒|万|亿|毫克|千克|公斤|克|片|粒|毫升|升|公里|千米|米|小时)"""
    )
    // Keep a unit attached to its value, including a currency symbol or a range sign.
    private val critical = Regex(
        """(?:[¥￥€£$]|人民币|负|正负)\s*(?=\d|[零〇一二两三四五六七八九十百千万亿])|""" +
            """(?:\d+(?:[.,]\d+)?|[零〇一二两三四五六七八九十百千万亿]+)\s*(?:点半|分钟|个月|万元|英镑|欧元|美元|日元|人民币|mg|kg|ml|g|GB|TB|MB|片|粒|盒|袋|座|层|楼)|""" +
            """今天|明天|昨天|后天|前天|上午|下午|晚上|凌晨|中午|周末|(?:上|下|本)?(?:周|星期|礼拜)[一二三四五六日天]?|""" +
            """[A-Z]{2,}[A-Z0-9-]*|[A-Z][a-z]+[A-Z][A-Za-z0-9]*"""
    )

    private val negation = Regex("""不能|不|没|别|未|勿|禁止|无|否|莫|拒绝|\b(?:no|not|never|without)\b|n[’']t\b""", RegexOption.IGNORE_CASE)

    fun speechLanguage(text: String) = if (text.any { it in '一'..'鿿' }) 0 else 1

    fun selectedLanguage(text: String, preferred: Int): Int = when {
        text.any { it in 'ぁ'..'ヿ' } -> 2
        text.any { it in '가'..'힣' } -> 6
        text.any { it in '一'..'鿿' } -> preferred.takeIf { it == 18 || it == 37 || it == 2 } ?: 0
        text.any { it in 'А'..'я' } -> preferred.takeIf { it == 32 || it == 34 || it == 24 } ?: 5
        text.any { it in 'A'..'Z' || it in 'a'..'z' } && preferred in listOf(0, 18, 37, 2, 6) -> 1
        else -> preferred
    }

    private val speaker = Regex("""我们|你们|他们|她们|它们|我|你|他|她|您|\b(?:I|we|you|he|she|they)\b""", RegexOption.IGNORE_CASE)
    private val tentative = Regex("""可能|或许|也许|似乎|大概|估计|未必|不一定|恐怕|\b(?:might|may|perhaps|possibly|probably)\b""", RegexOption.IGNORE_CASE)
    private val conditional = Regex("""如果|假如|只要|除非|倘若|要是|\b(?:if|unless)\b""", RegexOption.IGNORE_CASE)

    // A matching number of negative words does not preserve "must not" vs "need not".
    private val modalities = Regex(
        """不能|不能够|不必|无需|不得|不准|禁止|请勿|不要|没有|未能|未必|尚未|从未|绝不|必须|一定要|应该|建议|可能|也许|至少|至多|除非|如果|只要|只有|""" +
            """\b(?:must|should|never|unless|if|might|may|cannot|could|probably|possibly|without)\b""",
        RegexOption.IGNORE_CASE
    )

    // Equal negative counts can still reverse two instructions. Compare the position
    // of each negative relative to actions, independent of commas and filler words.
    private val actionBoundary = Regex(
        """取消|同意|拒收|参加|出席|开会|请假|保留|[买卖借付收退转寄取删签订锁发去来]|""" +
            """\b(?:send|delete|keep|pay|cancel|buy|sell|accept|decline|attend|go|come)\b""",
        RegexOption.IGNORE_CASE
    )

    private val polarityMarker = Regex("${negation.pattern}|${actionBoundary.pattern}", RegexOption.IGNORE_CASE)

    private fun polarity(text: String): List<String> =
        if (!negation.containsMatchIn(text)) emptyList()
        else polarityMarker.findAll(text).map { if (negation.matches(it.value)) "-" else it.value.lowercase() }.toList()

    // Re-check even cached outputs against the current dictionary. A prompt contains
    // no private glossary when rewriting in the same language.
    fun preservesTerms(source: String, result: String, terms: List<Pair<String, String>>): Boolean {
        if (terms.isEmpty() || source == result) return true
        val words = terms.map { it.first }.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }
        if (words.isEmpty()) return true
        val pattern = Regex(words.joinToString("|") { Regex.escape(it) })
        fun sequence(s: String) = pattern.findAll(s).map { it.value }.toList()
        return sequence(source) == sequence(result)
    }

    // Only normalize within a complete pair of delivery instructions. An omitted
    // object in the negative clause refers to the first object, never another file.
    private const val document = """(?:文件|资料|报告|材料|附件|合同)"""
    private const val delivery = """(?:发给|发送给|转交给)"""
    private val deliveryPair = Regex(
        """(.{0,24}?(?:麻烦|请))[你您]([一-鿿0-9:：]{0,16})[把将]([一-鿿0-9]{0,8}$document)$delivery""" +
            """([一-鿿]{1,8})[，,](?:不要|请勿)(?:[把将]([一-鿿0-9]{0,8}$document))?$delivery([一-鿿]{1,8})([。！]?)"""
    )

    // null leaves unrelated requests on the ordinary validation path.
    internal fun sameDelivery(original: String, result: String): Boolean? {
        val source = deliveryPair.matchEntire(original) ?: return null
        val target = deliveryPair.matchEntire(result) ?: return false
        fun fields(match: MatchResult): List<String> {
            val (prefix, whenToSend, item, recipient, excludedItem, excludedRecipient, end) = match.destructured
            return listOf(prefix, whenToSend, item, recipient, excludedItem.ifEmpty { item }, excludedRecipient, end)
        }
        return fields(source) == fields(target)
    }

    fun checked(original: String, proposal: String): String {
        val result = proposal.trim()
        if (result.isEmpty() || result.length > original.length * 2 + 12 ||
            "<｜" in result || "<|" in result) return original
        if (HyQuality.leaked(original, result)) return original
        sameDelivery(original, result)?.let { return if (it) result else original }
        fun speakers(s: String) = speaker.findAll(s).map { it.value.lowercase() }.distinct().toList()
        fun intent(s: String) = modalities.findAll(s.replace("没有办法", "没法")).map { it.value.lowercase() }.toList()
        if (intent(original) != intent(result) || speakers(original) != speakers(result) ||
            tentative.containsMatchIn(original) != tentative.containsMatchIn(result) ||
            conditional.containsMatchIn(original) != conditional.containsMatchIn(result) ||
            original.any { it == '?' || it == '？' } != result.any { it == '?' || it == '？' }) return original
        // Sorting amounts could silently swap payer and recipient. Keep order and multiplicity.
        fun literals(s: String) = protectedText.findAll(s).map { it.value }.toList()
        fun facts(s: String) = critical.findAll(s).map { it.value.trim() }.toList()
        if (literals(original) != literals(result) || facts(original) != facts(result) ||
            polarity(original) != polarity(result)) return original
        val main = original.filter(Char::isLetter).groupingBy { Character.UnicodeScript.of(it.code) }
            .eachCount().maxByOrNull { it.value }?.key ?: return original
        return if (result.any { it.isLetter() && Character.UnicodeScript.of(it.code) == main }) result else original
    }
}
