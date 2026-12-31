// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import org.junit.Assert.*
import org.junit.Test

class DictationContextTest {
    private val context = DictationContext

    @Test fun preserveNumbersAndUnits() {
        val original = "先留24套备用。"
        val en = "Keep 24 sets as spares."
        assertTrue(context.canGroup(original, original, true))
        assertTrue(context.canGroup(original, en, false))
        assertTrue(context.complete(original, original, en, true))
        assertTrue(context.complete(original, en, "预留24套。", false))
        for (s in listOf("预留42套。", "预留24套和2箱。", "预留24台。", "预留24set。", "预留-24套。", "24", "预留024套。"))
            assertFalse(s, context.complete(original, en, s, false))
        assertFalse(context.complete("早上7:05出发。", "Leave at 7:05.", "早上7点50出发。", false))
        assertFalse(context.complete("还剩1.3公里。", "1.3 km left.", "还剩1.3米。", false))
        assertFalse(context.complete("取3套送7套", "Get 3 sets and send 7", "取7套送3套", false))
    }

    @Test fun skipMixedTextAndProtectedSpans() {
        for (s in listOf("给Kevin留8套", "往R62发", "18/03", "填入-35", "邮件发给abc@x.cn", "拿出3个。别给他。",
                "取件码2271", "工号009号", "是零下15度", "发票号码2464", "第七页. 留下13箱。",
                "去https://a.com/41", "转给何医生/32", "文件C:\\a12", "存到`41`", "量为80%"))
            assertFalse(s, context.canGroup(s, s, true))
        assertFalse(context.canGroup("给李林。", "Send to John21.", false))
        assertFalse(context.canGroup("给李林。", "Tell Dr. Li. Come at 2.", false))
        assertTrue(context.canGroup("早上7:05出发。", "早上7:05出发。", true))
        assertTrue(context.canGroup("请转给林教授。", "Please forward to Prof. Lin.", false))
        assertTrue(context.canGroup("明早见。", "See you at 7 a.m.", false))
    }

    @Test fun wrapperAndInsertedEnglishAreWarnings() {
        val a = "转给纪老师。"
        assertTrue(context.holdPrefix(a,"翻译为流畅的简体中文"))
        assertTrue(context.extraText(a,"翻译为简体中文是：**寄给** Ji"))
        assertFalse(context.extraText("翻译为中文：谢谢", "翻译为中文：谢谢"))
        assertTrue(context.addedEnglish("留24套", "留下24sets"))
        assertFalse(context.addedEnglish("给Amy留24套", "请给Amy留24套"))
    }

    @Test fun failedGroupNeverCreatesAnEnglishIdentifier() {
        assertTrue(context.needsSpace('t', "32", true))
        assertTrue(context.needsSpace('2', "箱。", false))
        assertFalse(context.needsSpace('2', "。", true))
        assertFalse(context.needsSpace(' ', "32", true))
        assertFalse(context.needsSpace(null, "32", true))
    }
}
