/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * G84：手机号**前缀补全**内核。
 *
 * 用户在 26 键/九键里连打数字（`1381234…`）时，候选条可以给出「这个前缀对应的完整号码」，
 * 点一下把剩下的位补上，少按几下。本对象只做**纯匹配**，不读通讯录、不碰权限、不异步。
 *
 * 什么时候给（全部满足才给）：
 * 1. 已输入**至少 [MIN_DIGITS] 位**，且**全是 ASCII 数字**。不足七位时命中面太宽（`138` 能
 *    对上半个通讯录），只会在候选条上刷一排长号码，不给。
 * 2. 某个联系人号码**以这串为前缀**（含完全相等）。只给「同一串往后接几位」的补全，
 *    中间缺位、末位猜错的情况一律不做——那是猜，猜错会把用户带到别人的号码上。
 * 3. 返回的号码**只含数字**：通讯录里可能存成 `+86 138-1234-5678`，候选 chip 是要上屏的
 *    文本，只给数字最稳；格式（空格/横线/括号）不进 chip，也就不做还原。
 *
 * 多个号码命中时（[max] 条以内）：完全相等的一条排最前（用户已经打全了，命中度最高），
 * 其余按**号码长度降序**，长度相同保持通讯录顺序。若一个命中的号码是另一个命中号码的前缀
 * （同一号码被存成 7 位与 11 位两种写法），只保留更长的那个——两个都在候选条上几乎看不出
 * 差别，占位不值。
 *
 * 纯 Kotlin、无 Android 依赖：单测直接跑 JVM。
 *
 * 接线 TODO（**需 G84-接入 一步**，本任务只做内核，不接线）：
 * 候选条在 `HorizontalCandidateComponent.showCandidates` 里有一条数字串分支
 * （app/src/main/java/org/fcitx/fcitx5/android/input/candidates/horizontal/
 * HorizontalCandidateComponent.kt:2471 `val digits = NineKeyLocalCandidates.code()`），
 * 现在只在那里调 `CandidateFormatSuggestions.suggest`。接线的三步：
 * 1. 数据源：不要在这里直接查 `ContactsProvider`。仓库里已有
 *    `org.fcitx.fcitx5.android.data.contacts.ContactsSuggestion`：它的 `ContactRecord`
 *    （app/src/main/java/org/fcitx/fcitx5/android/data/contacts/ContactsSuggestion.kt:38）
 *    已经带 `phones`，且它在后台线程读、带内存缓存与权限开关（[ContactsCandidateInjector]
 *    的 17.4 路径就是范例）。把记录映射成 `name to phone` 的 `List<Pair<String, String>>`
 *    再传进来。
 * 2. 线程：取通讯录必须走 `Dispatchers.IO`（参考 `scheduleContacts`），结果回来后再请求渲染；
 *    [suggest] 本身是同步纯函数，可以放在 `Dispatchers.Default` 里跑。
 * 3. 只在「本轮输入是纯数字串且长度 ≥ [MIN_DIGITS]」时调用，命中为空就什么都不加，别影响
 *    现有数字格式化 chip（`CandidateFormatSuggestions`）的顺序。
 */
internal object PhoneCompletion {

    /** 少于这么多位不做补全：命中面太宽，等于噪声。 */
    const val MIN_DIGITS = 7

    /**
     * 按前缀补全号码。
     *
     * @param digits 已输入的数字串；含任何非数字字符（空格、`-`、`+`、中文数字）都返回空表，
     *   不做「先清洗再匹配」——输入侧清洗是另一层的事，内核不接受模糊输入。
     * @param contacts `(显示名, 号码)`；号码里的非数字字符在比较前丢弃（`+86 138-1234-5678`
     *   按 `8613812345678` 比较），**不**去国家码、**不**补前导 0，避免猜出错误号码。
     *   显示名不参与匹配，也不进返回值（姓名标注由调用方决定，例如放进 `contentDescription`）。
     * @param max 最多返回几条；非正数返回空表。
     * @return 至多 [max] 条纯数字号码，完全相等的最前，其余长的在前。
     */
    fun suggest(digits: String, contacts: List<Pair<String, String>>, max: Int = 3): List<String> {
        if (max <= 0) return emptyList()
        if (digits.length < MIN_DIGITS) return emptyList()
        if (!digits.all { it in '0'..'9' }) return emptyList()

        val matches = ArrayList<String>()
        val seen = HashSet<String>()
        for ((_, number) in contacts) {
            val normalized = digitsOf(number)
            if (normalized.length < digits.length) continue
            if (!normalized.startsWith(digits)) continue
            if (seen.add(normalized)) matches.add(normalized)
        }
        if (matches.isEmpty()) return emptyList()

        val out = ArrayList<String>(minOf(max, matches.size))
        // 完全相等的那条先占位：用户已经把号码打全了，它比任何「更长的号码」都更该在第一位。
        if (matches.any { it == digits }) out += digits
        // 其余按长度降序；sortedByDescending 是稳定排序，等长仍按通讯录顺序。
        for (candidate in matches.sortedByDescending { it.length }) {
            if (out.size >= max) break
            if (candidate == digits) continue
            // 更长的命中号码已经覆盖了它（同一号码的短写法），不再重复占位。
            if (out.any { it.length > candidate.length && it.startsWith(candidate) }) continue
            out += candidate
        }
        return if (out.size > max) out.take(max) else out
    }

    /** 只留 ASCII 数字；`+86 138-1234-5678` → `8613812345678`。 */
    private fun digitsOf(value: String): String {
        val out = StringBuilder(value.length)
        for (ch in value) {
            if (ch in '0'..'9') out.append(ch)
        }
        return out.toString()
    }
}
