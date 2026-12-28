// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.*
import org.junit.Test

class SpeechEditorTest {
    @Test fun scopeAndSafety() {
        for (s in listOf("嗯嗯，我们下次再见","我没说他不来我说他不一定来","这件事非常非常重要","合同先别发",
            "他问我周三不对是周四去上海","周三不对是周四吗？","我周三不对是周四去上海还是算了",
            "那个戴帽子的人","订单编号是AB-1200","上午十点不对十一点见","“嗯，我想问一下”",
            "1.25万元不对是5元","别发给小林不对发给小周","收到收到","今天不上班")) {
            assertEquals(s, s, SpeechEditor.local(s))
        }
    }
    @Test fun exactCorrections() {
        assertEquals("我们后天下午四点开会",SpeechEditor.local("我们明天下午三点不对改成后天下午四点开会"))
        assertEquals("我周四去上海",SpeechEditor.local("我周三，不对，是周四去上海"))
        assertEquals("我想问一下地铁站在哪里",SpeechEditor.local("嗯，我想问一下地铁站在哪里"))
        assertEquals("我明天来",SpeechEditor.local("我我明天来"))
        val items = "第一买苹果第二买香蕉第三买牛奶"
        assertEquals("1. 买苹果\n2. 买香蕉\n3. 买牛奶",SpeechEditor.local(items))
        assertEquals(items,SpeechEditor.local(items,false))
    }
    @Test fun rejectUnlicensedSubstitution() {
        val source = "请发给小林不对发给小周"
        assertEquals("请发给小周",SpeechEditor.accept(source,"请发给小周。"))
        listOf("请发给小吴","请发给小周和小林","","请发给小周，明天。").forEach {
            assertEquals(source,SpeechEditor.accept(source,it))
        }
    }
    @Test fun preserveUnitsAndWholeRelations() {
        assertEquals("请发给小周",SpeechEditor.local("请发给小林不对发给小周"))
        assertEquals("开会是4月12号上午九点",SpeechEditor.local("开会是3月12号上午九点不对是4月12号上午九点"))
        assertEquals("收到12份文件",SpeechEditor.local("收到21份，不对，是12份文件"))
        assertEquals("明早接他的是我妈",SpeechEditor.local("嗯明早接他的是我爸不对是我妈"))
        assertEquals("出门记三件事：\n1. 把窗关好\n2. 拔掉插头\n3. 给猫添水",
            SpeechEditor.local("出门记三件事，第一，把窗关好，第二，拔掉插头，第三，给猫添水。"))
        for (text in listOf("第一名小王第二名小李第三名小张","请别发给小林不对发给小周",
            "明天上午八点不对改成九点","这批是12箱不对是20份","4个不对3个不对2个","我没说是我爸不对是我妈")) {
            assertEquals(text, text, SpeechEditor.local(text))
        }
    }
}
