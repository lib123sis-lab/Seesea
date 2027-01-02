// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.data.lexicon.MixedReadingIndex
import org.fcitx.fcitx5.android.input.candidates.horizontal.StripEntries
import org.junit.Assert.*
import org.junit.Test

class PinyinSpillTest {
    @Test fun independentUnconvertedRunsDoNotHideEachOther() {
        assertTrue(PinyinSpill.matches("app下zai", "appxiazai"))
        assertTrue(PinyinSpill.matches("你hao世jie吗", "nihaoshijiema"))
        assertTrue(PinyinSpill.matches("㐀uyuanxing", "xvyuanxing"))
        assertFalse(PinyinSpill.matches("app用wifi", "appyongwifi"))
        assertFalse(PinyinSpill.matches("打开app用wifi下载", "dakaiappyongwifixiazai"))
        assertFalse(PinyinSpill.matches("你hao世jie吗", "qitapinyin"))
    }

    @Test fun preservesClicksAndMixedWords() {
        val page = StripEntries(arrayOf("星uyuanxing","许愿星","小丷vyuanxing","AI助手","许愿xing","微信App","xvyuan星","星巴克"), intArrayOf(0,-21,2,3,4,5,6,7))
        page.removeSpills("xv'yuan xing")
        assertEquals(listOf("许愿星","AI助手","微信App","星巴克"), page.words.toList())
        assertEquals(listOf(-21,3,5,7),page.ids.toList())
        assertFalse(PinyinSpill.matches("下载app","xiazaiapp"))
        assertFalse(PinyinSpill.matches("wifi密码","wifimima"))
        assertTrue(PinyinSpill.matches("就vmin","jvmin"))
        assertTrue(PinyinSpill.matches("⬇️","xvyuanxing"))
        assertFalse(PinyinSpill.matches("👌","hao"))
        assertTrue(PinyinSpill.matches("↓","xvyuanxing"))
        assertTrue(PinyinSpill.matches("许yuan星","xuyuanxing"))
        assertFalse(PinyinSpill.matches("查app吗","chaappma"))
        assertTrue(PinyinSpill.matches("其vnian","qvnian"))
        assertFalse(PinyinSpill.matches("A股","agu"))
        assertTrue(PinyinSpill.matches("我men","women"))
    }
    @Test fun spellingVariantsWithoutCorrection() {
        val index = MixedReadingIndex(sequenceOf("许愿星\txu'yuan'xing","居民\tju'min","去年\tqu'nian","女儿\tnv'er","路上\tlu'shang"))
        for (code in listOf("xvyuanxing","xuyuanxing","jvmin","qvnian","nver")) assertFalse(code,index.lookup(code,false).isEmpty())
        assertTrue(index.lookup("lvshang",false).isEmpty())
    }
}
