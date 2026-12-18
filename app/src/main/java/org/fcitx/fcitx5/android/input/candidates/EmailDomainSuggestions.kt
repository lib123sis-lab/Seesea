/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * 26 键里输入 `@` 之后给出的邮箱后缀候选。
 *
 * 26 键的 `@` 是**立即上屏**的符号：敲完它编辑器里已经有 `@`，preedit 为空。所以候选条给的
 * 是裸后缀（`qq.com`），点一下就是 `commitAuxiliary` 把后缀插到光标后，拼成 `a@qq.com`；
 * 不能给完整地址，否则 `@` 会被连同前面的本地部分一起替换掉。
 *
 * 触发条件是「光标前刚刚落下的那一段以 `@` 结尾」：[noteCommitted] 由唯一落屏出口
 * [org.fcitx.fcitx5.android.input.FcitxInputMethodService.commitText] 记账。已经敲了 `@q`
 * 或 `@qq.com` 时状态已被清掉，不再给候选——那时用户已经在收窄，继续弹一排后缀会盖住真正的候选。
 */
internal object EmailDomainSuggestions {

    /**
     * 常见邮箱域。顺序即优先级，前八个按用户实测的主流度排：
     * qq / gmail / 163 / outlook / 126 / hotmail / icloud / yahoo。
     * 其余域名只保留在表里作为后续扩展，不再出现在候选条上（见 [committedChips]）。
     */
    private val DOMAINS = listOf(
        "qq.com",
        "gmail.com",
        "163.com",
        "outlook.com",
        "126.com",
        "hotmail.com",
        "icloud.com",
        "yahoo.com",
        "foxmail.com",
        "sina.com",
        "sohu.com",
        "aliyun.com",
        "139.com",
        "yeah.net",
        "189.cn",
        "me.com",
        "protonmail.com",
        "gmx.com",
        "zoho.com",
        "mail.ru",
    )

    /** `@` 后面还在继续打字（`a@qq`）时最多给八个：再多会把真正的中文候选挤出首屏。 */
    const val MAX_DOMAINS = 8

    private val state = EmailChipState()

    /**
     * `@` 之前的部分。只接受纯 ASCII 的可见字符——中文、空格、控制字符都说明用户不是在写邮箱，
     * 这时返回 null 不打扰。
     */
    fun localPart(preedit: String): String? {
        if (!preedit.endsWith("@")) return null
        val local = preedit.dropLast(1)
        if (local.isEmpty() || local.length > 64) return null
        if (!local.all { it.code in 0x21..0x7E && it != '@' }) return null
        return local
    }

    /**
     * 26 键里 `@` 是**立刻上屏**的符号，不是 preedit 的一部分：敲完 `@` 时 preedit 已经空了，
     * `chips(preedit)` 永远看不到它以 `@` 结尾——用户报「按 @ 没有后缀候选」就是这个原因。
     * 所以上屏路径在提交 `@` 时记一个「刚打完 @」的状态，候选条据此在 preedit 为空时给裸后缀。
     */
    fun isArmed(): Boolean = state.armed

    /**
     * 上屏路径的**唯一出口** `FcitxInputMethodService.commitText` 每次落屏前调用。
     *
     * `@` 在 26 键里是立即上屏的符号，`sendKeyEvent`/候选/符号页最后都会汇到 commitText，
     * 所以在这里记「最后一字符是 @」既不会漏也不会重复记账。提交别的字符（字母、汉字、
     * 表情）立刻把状态清掉：用户已经开始收窄地址，后缀列表必须让位。
     */
    fun noteCommitted(text: String, beforeAt: String? = null) {
        if (!state.noteCommitted(text, beforeAt)) return
        log(
            "noteCommitted text=[$text] armed=${state.armed} " +
                "local=[${state.localPart}] chips=${committedChips().size}"
        )
        notifyChanged()
    }

    /**
     * G85：`@` 前刚上屏的本地部分（`zhang`）。候选条用它给 [EmailLocalSuggestions] 补全
     * 本地部分——`@` 已经上屏，preedit 里没有这段字母了。
     */
    fun pendingLocalPart(): String = state.localPart

    /**
     * G85：域表里优先级最高的前 [count] 个。完整地址补全只取两个域（见
     * `CandidateChipWiring.MAX_LOCAL_DOMAINS` 的取舍），不再乘满 [MAX_DOMAINS]。
     */
    fun topDomains(count: Int): List<String> =
        if (count <= 0) emptyList() else DOMAINS.take(minOf(count, DOMAINS.size))

    /**
     * `@` 已上屏、还没有继续打字时给出的裸后缀（`qq.com`）。
     *
     * 只给前八个（[MAX_DOMAINS]）：用户实测「按 @ 后一排后缀滑不完，前面的国内常用域名反而
     * 被挤到后面」，收敛到 qq/gmail/163/outlook/126/hotmail/icloud/yahoo 这八个覆盖绝大多数人。
     */
    fun committedChips(): List<String> = if (state.armed) DOMAINS.take(MAX_DOMAINS) else emptyList()

    fun clearArmed() {
        if (!state.clear()) return
        log("clearArmed")
        notifyChanged()
    }

    /**
     * 诊断日志。状态机已经更新完了，日志本身失败（例如 JVM 单测里 `android.util.Log` 未实现）
     * 不能反过来影响候选，所以整段包 `runCatching`。
     */
    private fun log(message: String) {
        runCatching { android.util.Log.i("EMAILCHIP", message) }
    }

    /**
     * 候选条监听器（弱引用，与 [NineKeyLocalCandidates.setChangeListener] 同一模式）。
     *
     * 提交 `@` 之后引擎既没有 preedit 也没有候选事件，界面不会自己重画；没有这个回调，
     * 即使状态正确、可见性判断正确，候选条也要等下一次按键才会出现。
     */
    private var changeListener: java.lang.ref.WeakReference<() -> Unit>? = null

    fun setChangeListener(listener: (() -> Unit)?) {
        changeListener = listener?.let { java.lang.ref.WeakReference(it) }
    }

    private fun notifyChanged() {
        changeListener?.get()?.invoke()
    }

    /** 候选条要显示的完整地址；不满足触发条件时返回空表。 */
    fun chips(preedit: String): List<String> {
        val local = localPart(preedit) ?: return emptyList()
        return DOMAINS.take(MAX_DOMAINS).map { "$local@$it" }
    }
}
