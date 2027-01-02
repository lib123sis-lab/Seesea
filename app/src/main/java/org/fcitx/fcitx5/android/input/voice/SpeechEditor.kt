// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

/** Local revision, independent of the original recognition stream. */
internal object SpeechEditor {
    private val protected = Regex("[“”「」『』\"<>]|原话|原文|逐字|口头禅|语气词|是不是|对不对|不对劲|不对称|不对等|不对付|不对吗|不对吧")
    private val filler = Regex("^(?:嗯|呃+|那个[，, ])[，, ]*(?=我想|我要|我们|我有|请问|麻烦|可以|今天|明天|明早|早上|下午|晚上|刚才|帮我)")
    private val stutter = Regex("^(我|你|他)\\1{1,2}(?=想|需要|明天|今天|打算|准备|已经|刚才)")
    private val action = Regex("(发给|通知|联系|转给|安排给)([\\u3400-\\u9fff]{2,4})[，,。 ]*(?:不对|说错了)[，,。 ]*(?:改成|是)?\\1([\\u3400-\\u9fff]{2,4})")
    private val unsafe = Regex("[没勿别否禁止不无未非]|不要|取消|或者|还是|如果|假如|是否|[?？]")
    private val objectBoundary = Regex("((?:接|等|找|联系|通知|发给)[你她他])(说错了)")
    private fun eligible(text: String) = text.length in 4..512 && !protected.containsMatchIn(text) &&
        !DictationIntent.preserve(text) && !DictationRepair.disallow(text) &&
        SpeechEditGuard.allow(text.replace(objectBoundary, "$1，$2"))

    // Compile the small parser off the UI thread. Never load either recognizer here.
    fun prepare() {
        draft("通知甲经理不对通知乙经理", true)
    }

    private val formatting = Regex("[，。！？；、：,!?;:。\\s]")
    fun needsChoice(original: String, revised: String): Boolean {
        if (original == revised || revised.isBlank() || original.isBlank()) return false
        return original.replace(formatting, "") != revised.replace(formatting, "")
    }

    private val deniedAction = Regex("(?:别|没|不要|不得|禁止|并非|不能|不许|没有|并未)(?:再|去|让|给|请|把|叫|直接)?(?:联系|发|寄|印|送|买|订|通知|转|交|留|要|拿|改|安排|定|带|告诉)")
    private val revision = Regex("不对|更正|改成|说错|口误|不变|最后定|最终定|最后确定|最终确定|记错了|纠正一下|哦不|改到")
    private val acknowledgement = Regex("^(?:嗯+|诶+)[，, ]*(?:我|我们)(?:已经|都)?(?:明白|知道|理解|清楚|了解|同意|收到(?:通知|消息|邮件|文件)?)(?:了|你的意思了?|您的意思了?|这件事了?)?[。！! ]*$")

    fun draft(text: String, punctuation: Boolean): String {
        if (SpokenChinese.preserve(text) || acknowledgement.matches(text) || '《' in text || '》' in text) return text
        // Keep independent sentences independent. A revision in one must
        // never replace an argument in the preceding sentence.
        if (punctuation && text.indexOf('。') in 1 until text.lastIndex &&
            !DictationSpans.hasListHeader(text) && !text.contains('\n')) {
            val pieces = text.split('。')
            if (pieces.size <= 12) return buildString(text.length) {
                pieces.forEachIndexed { i, sentence ->
                    val part = if (i == pieces.lastIndex) sentence else "$sentence。"
                    append(if (part.length < 4 || acknowledgement.matches(part)) part else sentenceDraft(part, true))
                }
            }
        }
        return sentenceDraft(text, punctuation)
    }

    private fun sentenceDraft(raw: String, punctuation: Boolean): String {
        val changing = revision.containsMatchIn(raw)
        if (changing && deniedAction.containsMatchIn(raw)) return raw
        if (!changing && (FluencyEditor.mentionsPause(raw) || SpokenClauses.preserve(raw))) return raw
        if (punctuation && !changing) {
            if (SpokenRegister.preserve(raw) || SpeechPhrases.preserve(raw)) return raw
            WrittenChinese.position(raw)?.let { return it }
            SpokenClauses.rewrite(raw)?.let { return it }
        }
        val text = if (punctuation && !changing) SpeechPhrases.revise(SpokenRegister.normalize(raw)) else raw
        val segmented = OralSegments.edit(text, punctuation)
        if (segmented == null || (changing && CorrectionAlignment.unresolvedCount(text))) CorrectionAlignment.resolve(text)?.let { return it }
        if (changing && segmented != null && CorrectionAlignment.unresolvedCount(text) && CorrectionAlignment.unresolvedCount(segmented)) return text
        if (segmented != null && (changing || segmented.contains('\n') || segmented.length > text.length)) return segmented
        val source = if (punctuation && !changing && segmented == null)
            WrittenChinese.compose(text) else segmented ?: text
        val first = SpokenChinese.suggestChecked(source, punctuation)
        val revised = WrittenChinese.revise(source, first, punctuation)
        if (changing || revised.length < 6 || DictationSpans.hasListHeader(revised)) return revised
        val result = if (revised == source) FluencyEditor.clean(revised) else revised
        return if (punctuation) SpokenClauses.smooth(FluencyEditor.trimPauses(result)) else result
    }

    fun local(text: String, punctuation: Boolean = true): String {
        if (text.length !in 4..512) return text
        if ("我说的是" in text || "留着" in text || "不是" in text || "说反了" in text) {
            DictationRepair.explicitCorrection(text)?.let { return it }
        }
        val changing = "不对" in text || "说错了" in text || "口误" in text || "哦不" in text
        val special = "月份了" in text || "说反了" in text || "又数了一下" in text || ("等等" in text && "还是" in text)
        val list = punctuation && "第一" in text && "第二" in text
        val fillerPresent = '嗯' in text || '呃' in text || "那个" in text
        val duplicate = text[0] == text[1] || '，' in text || ',' in text || ' ' in text
        if (!changing && !special && !list && !fillerPresent && !duplicate) return text
        if (!changing && !special && !list && !fillerPresent && text[0] != text[1] &&
            !DictationRepair.mayRestart(text)) return text
        if (!eligible(text)) return text
        val trimmed = if (fillerPresent) text.replaceFirst(filler, "") else text
        val base = if (trimmed.length > 1 && trimmed[0] == trimmed[1]) trimmed.replaceFirst(stutter, "$1") else trimmed
        val smooth = DictationRepair.smooth(base)
        if (special || (changing && smooth != text)) DictationRepair.explicitCorrection(smooth)?.let { return it }
        val span = if (changing) DictationSpans.correct(smooth) else smooth
        val corrected = if ((changing || special) && span == smooth) DictationRepair.repair(smooth) else span
        return if (list) DictationSpans.layout(corrected) else corrected
    }

    fun proposal(text: String): String? {
        if (!eligible(text) || text.length > 96) return null
        val m = action.find(text) ?: return null
        val (verb, old, new) = m.destructured
        val prefix = text.take(m.range.first)
        val tail = text.drop(m.range.last+1)
        if (tail.isNotBlank() && tail.first() !in "，,。！ ") return null
        if (old.any { it in "和与及或再也" } || new.any { it in "和与及或再也" }) return null
        if (unsafe.containsMatchIn(prefix + old + new + text.drop(m.range.last+1))) return null
        return prefix + verb + new + text.drop(m.range.last+1)
    }

    fun accept(source: String, response: String): String {
        val target = proposal(source) ?: return source
        val punctuation = Regex("[，。！？、,!?\\s]")
        return if (target.replace(punctuation, "") == response.replace(punctuation, "")) target else source
    }
}
