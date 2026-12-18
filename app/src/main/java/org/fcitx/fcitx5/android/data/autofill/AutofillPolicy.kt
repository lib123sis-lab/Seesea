// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors

package org.fcitx.fcitx5.android.data.autofill

import java.util.Locale

/**
 * G8：自动填充的**全部**判定逻辑，刻意不依赖任何 `android.*` 类型，
 * 这样 [AutofillPolicyTest] 可以在纯 JVM 上覆盖字段过滤、截断、无权限判定与标签生成。
 *
 * 只允许两类字段：电话与邮箱。密码、验证码、银行卡等一律先判为 [FieldKind.BLOCKED]，
 * 无论它的 inputType 看起来多像电话/邮箱——过滤是“先拒绝”的，不是“后补救”的。
 *
 * 这里出现的 inputType 位是 `android.text.InputType` 的公开常量值，
 * 复制成字面量是为了让策略层不引入 Android 依赖；语义注释写在常量旁边。
 */
object AutofillPolicy {

    /** 单次 FillResponse 最多几条数据集；与联系人/剪贴板补全的“最多三条”一致。 */
    const val MAX_DATASETS = 3

    /** 数据集标签前缀；只描述“第几个”，不携带姓名。 */
    private const val LABEL_PREFIX = "联系人"

    enum class FieldKind {
        /** 用户通讯录里的电话号码。 */
        PHONE,

        /** 用户通讯录里的邮箱地址。 */
        EMAIL,

        /** 明确禁止填充的字段（密码/验证码/银行卡/PIN…）。 */
        BLOCKED,

        /** 与本次填充无关的字段。 */
        OTHER,
    }

    /**
     * 一个候选字段的“指纹”。[hints] 与 [inputType] 直接来自
     * `AssistStructure.ViewNode#getAutofillHints()` / `#getInputType()`；
     * [isTextField] 表示节点是否为 `View.AUTOFILL_TYPE_TEXT`（非文本节点一律不填）。
     */
    data class FieldSignal(
        val hints: List<String>?,
        val inputType: Int,
        val isTextField: Boolean,
    )

    /** [nodeIndex] 是字段在请求里的稳定序号，服务层用它回查 `AutofillId`。 */
    data class Target(val nodeIndex: Int, val kind: FieldKind)

    /** 一条可展示的数据集：同一序号上的电话与邮箱配套，缺失的一侧为 null。 */
    data class Offer(val phone: String?, val email: String?)

    // --- android.text.InputType 的公开常量值（见类型名注释） -----------------
    private const val CLASS_MASK = 0x0000000f
    private const val CLASS_TEXT = 0x00000001
    private const val CLASS_NUMBER = 0x00000002
    private const val CLASS_PHONE = 0x00000003

    private const val VARIATION_MASK = 0x00000ff0
    private const val TEXT_VARIATION_EMAIL_ADDRESS = 0x00000020
    private const val TEXT_VARIATION_PASSWORD = 0x00000080
    private const val TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090
    private const val TEXT_VARIATION_WEB_PASSWORD = 0x000000b0
    private const val TEXT_VARIATION_WEB_EMAIL_ADDRESS = 0x000000d0
    private const val NUMBER_VARIATION_PASSWORD = 0x00000010

    /**
     * 禁止填充的关键词。命中任何一个就直接 [FieldKind.BLOCKED]，优先于电话/邮箱判定。
     * 用子串匹配是因为 OEM 的 hint 写法五花八门（`smsOTPCode`、`one-time-code`、
     * `creditCardNumber`、`postalCode`…）。
     */
    private val BLOCKED_HINTS = listOf(
        "password",
        "passwd",
        "passcode",
        "pwd",
        "otp",
        "one-time",
        "onetime",
        "verification",
        "authcode",
        "securitycode",
        "cvv",
        "cvc",
        "creditcard",
        "credit",
        "card",
        "bank",
        "pin",
        "code",
    )

    private val PHONE_HINTS = listOf("phone", "telephone", "mobile")

    /**
     * 判定一个字段属于哪一类。顺序很重要：非文本 -> 禁止关键词 -> 密码 inputType ->
     * 电话 -> 邮箱 -> 纯 inputType 推断 -> 其它。
     */
    fun classify(signal: FieldSignal): FieldKind {
        if (!signal.isTextField) return FieldKind.OTHER
        val hints = signal.hints
            ?.mapNotNull { it?.trim()?.lowercase(Locale.ROOT) }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        if (hints.any { hint -> BLOCKED_HINTS.any { hint.contains(it) } }) {
            return FieldKind.BLOCKED
        }
        if (isPasswordInputType(signal.inputType)) return FieldKind.BLOCKED
        if (hints.any { hint -> PHONE_HINTS.any { hint.contains(it) } || hint == "tel" }) {
            return FieldKind.PHONE
        }
        if (hints.any { hint -> hint.contains("email") || hint.contains("e-mail") }) {
            return FieldKind.EMAIL
        }
        val cls = signal.inputType and CLASS_MASK
        if (cls == CLASS_PHONE) return FieldKind.PHONE
        if (cls == CLASS_TEXT) {
            val variation = signal.inputType and VARIATION_MASK
            if (variation == TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == TEXT_VARIATION_WEB_EMAIL_ADDRESS
            ) {
                return FieldKind.EMAIL
            }
        }
        return FieldKind.OTHER
    }

    private fun isPasswordInputType(inputType: Int): Boolean {
        val cls = inputType and CLASS_MASK
        val variation = inputType and VARIATION_MASK
        return when (cls) {
            CLASS_TEXT -> variation == TEXT_VARIATION_PASSWORD ||
                variation == TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == TEXT_VARIATION_WEB_PASSWORD

            CLASS_NUMBER -> variation == NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /** 只保留可填字段，并记住它们在请求里的序号。 */
    fun targets(signals: List<FieldSignal>): List<Target> =
        signals.mapIndexedNotNull { index, signal ->
            when (val kind = classify(signal)) {
                FieldKind.PHONE, FieldKind.EMAIL -> Target(index, kind)
                FieldKind.BLOCKED, FieldKind.OTHER -> null
            }
        }

    /**
     * 把“可填字段 + 通讯录值”组合成不超过 [limit] 条数据集。
     *
     * - 没有任何可填字段、没有权限、没有任何值时返回空表（服务层据此静默 `onSuccess(null)`）；
     * - 电话与邮箱按同一序号配套（第 N 个电话配第 N 个邮箱），不跨联系人错配；
     * - 缺失一侧的值时该数据集只填存在的那一类；
     * - 值先去重再截断，避免同一号码/邮箱重复出现。
     */
    fun offers(
        targets: List<Target>,
        phones: List<String>,
        emails: List<String>,
        hasPermission: Boolean,
        limit: Int = MAX_DATASETS,
    ): List<Offer> {
        if (!hasPermission || limit <= 0 || targets.isEmpty()) return emptyList()
        val phoneNeeded = targets.any { it.kind == FieldKind.PHONE }
        val emailNeeded = targets.any { it.kind == FieldKind.EMAIL }
        if (!phoneNeeded && !emailNeeded) return emptyList()
        val usablePhones = if (phoneNeeded) phones.cleanValues() else emptyList()
        val usableEmails = if (emailNeeded) emails.cleanValues() else emptyList()
        val result = ArrayList<Offer>(limit.coerceAtMost(MAX_DATASETS))
        for (index in 0 until limit.coerceAtMost(MAX_DATASETS)) {
            val phone = usablePhones.getOrNull(index)
            val email = usableEmails.getOrNull(index)
            if (phone == null && email == null) continue
            result += Offer(phone, email)
        }
        return result
    }

    private fun List<String>.cleanValues(): List<String> =
        mapNotNull { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** 数据集标签只表明序号，例如 `联系人 1`；任何情况下都不包含姓名/号码。 */
    fun labelFor(ordinal: Int): String = "$LABEL_PREFIX $ordinal"
}
