/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates.horizontal

import org.fcitx.fcitx5.android.input.candidates.EmailDomainSuggestions
import org.fcitx.fcitx5.android.input.candidates.EmailLocalSuggestions
import org.fcitx.fcitx5.android.input.candidates.PhoneCompletion

/**
 * G84/G85 接线层：把两个纯函数内核的返回值收敛成候选条 chip 文本。
 *
 * 内核本身不做数量收敛，也不会替调用方决定「展示几条」；候选条的宽度是有限的，所以
 * 取舍集中在这里，组件只负责把结果追加到既有 chip 之后：
 *
 * - G84 [phoneChips]：号码补全最多 [MAX_PHONE_CHIPS] 条，文本就是号码本身。联系人姓名只
 *   参与内核内部的记录对应，**绝不**进入候选文本（隐私）。
 * - G85 [emailLocalChips]：本地部分最多 [MAX_LOCAL_PARTS] 个（内核上限），域名只取优先级
 *   最高的 [MAX_LOCAL_DOMAINS] 个。2 × 2 = [MAX_EMAIL_LOCAL_CHIPS] 条。
 *
 * 为什么 G85 不再乘满 `EmailDomainSuggestions.MAX_DOMAINS`（8）：本地部分 ≤2 与域名 ≤8
 * 的笛卡尔积是 16 条完整地址，候选条一页只放得下 2–3 枚，16 条意味着用户要翻五六页才能
 * 看到「本地部分补全」这件事本身，反而把真正想要的两条挤到后面。邮箱域名的长尾（sina、
 * sohu、me…）本来就很少是用户的下一个动作；先覆盖 qq / gmail 两个主流域，剩下的交给用户
 * 按 @ 后已有的裸后缀链路。这个上限写死在 [MAX_EMAIL_LOCAL_CHIPS]，不随域表增长而变大。
 *
 * 纯 Kotlin、无 Android 依赖：JVM 单测直接覆盖数量上限与「姓名不进文本」。
 */
internal object CandidateChipWiring {

    /** G84：号码补全最多几条，与 [PhoneCompletion.suggest] 的默认值保持一致。 */
    const val MAX_PHONE_CHIPS = 3

    /** G85：本地部分最多几个（与内核返回上限一致）。 */
    const val MAX_LOCAL_PARTS = 2

    /**
     * G85：拼完整地址时只取域表里优先级最高的两个（qq.com、gmail.com）。
     * 不取满 [EmailDomainSuggestions.MAX_DOMAINS]，见类注释里的取舍。
     */
    const val MAX_LOCAL_DOMAINS = 2

    /** G85：本地部分 × 域名的硬上限 = 2 × 2 = 4 条。 */
    const val MAX_EMAIL_LOCAL_CHIPS = MAX_LOCAL_PARTS * MAX_LOCAL_DOMAINS

    /**
     * G84：数字串 → 联系人号码补全。返回的每一条都是纯数字（内核保证），调用方直接当
     * `CandidateChipType.NUMBER` 的 chip 文本即可，不需要再清洗。
     *
     * @param contacts `(显示名, 号码)`；显示名不参与匹配，也不会出现在返回值里。
     */
    fun phoneChips(
        digits: String,
        contacts: List<Pair<String, String>>,
        max: Int = MAX_PHONE_CHIPS,
    ): List<String> {
        if (!looksLikePhoneRun(digits)) return emptyList()
        return PhoneCompletion.suggest(digits, contacts, max)
    }

    /**
     * G84：数字串是否**像**号码前缀（手机 `1…`、座机 `0…`、`400/800` 服务号、或带国家码 `86…`）。
     *
     * 候选条的这条数字串来自九键 `NineKeyLocalCandidates.code()`，它既是**字面数字**（九键的
     * 数字行）也是**拼音 T9 编码**（`946` 可以是 `zhang`）。内核只按数字前缀匹配，分不清两者；
     * 拼音编码永远不可能是以 1/0 开头的号码，所以先用「号码形状」把拼音串挡掉，避免用户打
     * `wang` 时候选条突然冒出通讯录里的 `400…` 号码。代价是 `86138…` 之外的非常见写法
     * 不做补全——补全本来就是省按键，猜错的代价比不做大得多。
     */
    fun looksLikePhoneRun(digits: String): Boolean {
        if (digits.length < PhoneCompletion.MIN_DIGITS) return false
        if (!digits.all { it in '0'..'9' }) return false
        return digits[0] == '1' || digits[0] == '0' ||
            digits.startsWith("400") || digits.startsWith("800") ||
            digits.startsWith("86")
    }

    /**
     * G85：`@` 是否落在 preedit 末尾、且它前面是一段小写字母（`zhangwei@` → `zhangwei`）。
     * 不是这个形状就返回 null，调用方保持既有行为不变。
     */
    fun lettersBeforeAt(preedit: String): String? {
        if (!preedit.endsWith("@")) return null
        val letters = preedit.dropLast(1).takeLastWhile { it in 'a'..'z' }
        return letters.ifEmpty { null }
    }

    /**
     * G85：`@` 前那段拼音 → 完整邮箱地址 chip。
     *
     * [EmailLocalSuggestions.suggest] 返回的本地部分自带 `@`（`zhang@`），拼域名时先去掉它，
     * 否则会得到 `zhang@@qq.com`。内核返回空表（切不动/有歧义/单音节）时这里也返回空表，
     * 候选条保持原样。
     */
    fun emailLocalChips(
        letters: String,
        domains: List<String> = EmailDomainSuggestions.topDomains(MAX_LOCAL_DOMAINS),
    ): List<String> = combine(EmailLocalSuggestions.suggest(letters), domains)

    /**
     * 本地部分 × 域名的笛卡尔积，顺序是「本地部分优先」：先给首音节的几个域，再给整串的，
     * 同一个本地部分的不同域相邻，用户扫一眼就能判断要不要换域。总数硬顶在
     * [MAX_EMAIL_LOCAL_CHIPS]。
     */
    fun combine(localParts: List<String>, domains: List<String>): List<String> {
        if (localParts.isEmpty() || domains.isEmpty()) return emptyList()
        val out = ArrayList<String>(MAX_EMAIL_LOCAL_CHIPS)
        for (local in localParts.take(MAX_LOCAL_PARTS)) {
            val base = local.removeSuffix("@")
            if (base.isEmpty()) continue
            for (domain in domains.take(MAX_LOCAL_DOMAINS)) {
                if (domain.isEmpty()) continue
                if (out.size >= MAX_EMAIL_LOCAL_CHIPS) return out
                val address = "$base@$domain"
                if (address !in out) out += address
            }
        }
        return out
    }
}
