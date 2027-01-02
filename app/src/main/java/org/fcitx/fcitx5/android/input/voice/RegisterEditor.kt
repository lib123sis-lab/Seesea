// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Sparse contextual edit classifier. Unmatched spans are copied byte for byte.
 * Only the fixed, non-factual expressions from its training vocabulary can change.
 */
internal object RegisterEditor {
    private class Edit(row: String) {
        private val parts = row.split('|', limit = 3)
        val source = parts[0]
        val target = parts[1]
        private val weights = parts[2].split(' ').associate {
            it.substringBefore('=') to it.substringAfter('=').toInt()
        }

        fun applyAt(s: String, i: Int): Boolean {
            if (!s.startsWith(source, i)) return false
            val end = i + source.length
            if (end >= s.length) return false
            // Quoted speech and proper noun suffixes must not be treated as fillers.
            val left = if (i == 0) "_" else s.substring(maxOf(0, i - 4), i)
            val right = s.substring(end, minOf(end + 4, s.length))
            when (source) {
                "那个，", "然后呢，", "就是说，", "我先说一下，", "我想表达的意思就是，" ->
                    if (left.last() !in "_，,。！？； ") return false
                "主要的问题就是说，" -> if (left.endsWith("呢，")) return false
                "的话，" -> {
                    val start = s.lastIndexOfAny(boundaries, i - 1) + 1
                    if (i - start !in 3..35 || !s.startsWith("如果", start) && !s.startsWith("要是", start)) return false
                }
                "我这边", "我们这边", "我个人感觉" ->
                    if (left.last() !in "_，,。！？； " && !left.endsWith("因为") && !left.endsWith("所以")) return false
            }
            var score = weights["X" + left.last() + right.first()] ?: 0
            for (width in 1..4) {
                if (width <= left.length) score += weights["L" + left.takeLast(width)] ?: 0
                if (width <= right.length) score += weights["R" + right.take(width)] ?: 0
            }
            return score >= RegisterWeights.threshold
        }
    }

    private val boundaries = "，,。！？；".toCharArray()
    private val actions = RegisterWeights.rows.map(::Edit)
        .sortedByDescending { it.source.length }.groupBy { it.source.first() }
    private val literal = Regex("的话题|原封不动|人家说|说的是|他告诉|她告诉|据说|复述|人称|怎么念|怎么读|叫作|例如|举例|地名|人名|意思是说")
    private val paragraph = Regex("^(?:嗯[，, ]*)?我先(?:讲|说)一下我的(?:想法|看法|意见)(?:啊|吧)?[，, ]+(?:就是)?(?:我觉得|我认为|我个人认为)?(?=我们|这个|目前|这次|现在|大家|如果)")
    private val request = Regex("^((?:麻烦|请)(?:您|你)?(?:帮我)?)把([^。，！？,!?]{2,28})给(核对|整理|审核|确认|检查|修改|更新)一下(?=[。，！？,!?]|$)")
    private val proposal = Regex("^(?:嗯[，, ]*)?我(?:个人)?(?:的建议|想提的建议)(?:呢|吧)?(?:是|就是)[，, ]*(?:咱们|我们)先([^。！？；，,]{2,42})[，, ]+(?:然后|之后)(?:呢)?[，, ]*(?:我们)?再([^。！？；，,]{2,42})([。]?)$")
    private val tasks = Regex("^([^，。？！；,!?;]{0,20}(?:要做的事(?:情)?|任务|工作安排|待办事项|计划|事项|安排|建议))(?:有|一共)?三(?:件事?|项|个|点)[，：:, ]+(?:第一(?:个|项|件)?(?:是|[，,、 ])|一是|首先)[，, ]*([^，,；。！？]{2,54})[，,；]+(?:第二(?:个|项|件)?(?:是|[，,、 ])|二是|其次)[，, ]*([^，,；。！？]{2,54})[，,；]+(?:第三(?:个|项|件)?(?:是|[，,、 ])|三是|最后(?:是)?|还有一个(?:就)?是)[，, ]*([^，,；。！？]{2,54})。?$")
    private val ambiguousList = Regex("[没不否]|例如|举例|可能|如果|或许|假设|为例|至少|最多|大约|左右|大概")
    fun ordered(text: String): String? {
        if (text.length !in 15..220 || '三' !in text || ambiguousList.containsMatchIn(text)) return null
        val m = tasks.matchEntire(text) ?: return null
        val (head, first, second, third) = m.destructured
        if (listOf(first,second,third).any { it.startsWith("名") || it.startsWith("章") || it.startsWith("等奖") }) return null
        return "${head}：\n1. $first\n2. $second\n3. $third"
    }

    fun revise(s: String): String {
        if (s.length !in 9..512 || '\n' in s || literal.containsMatchIn(s)) return s
        var body = s
        if (s.startsWith("我") || s.startsWith("嗯")) {
            proposal.matchEntire(s)?.let { return proposal.replaceFirst(s, "我建议我们先$1，再$2$3") }
            body = paragraph.replaceFirst(s, "我认为，")
        }
        if (body.startsWith("请") || body.startsWith("麻烦")) body = request.replaceFirst(body, "$1把$2$3一下")
        val result = StringBuilder(body.length)
        var i = 0
        while (i < body.length) {
            val selected = actions[body[i]]?.firstOrNull { it.applyAt(body, i) }
            if (selected == null) result.append(body[i++]) else {
                result.append(selected.target)
                i += selected.source.length
            }
        }
        return if (result.length >= 4 && result.length * 2 >= s.length) result.toString() else s
    }
}
