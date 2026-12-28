// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

import java.io.IOException
import java.util.Collections
import org.fcitx.fcitx5.android.utils.appContext
import timber.log.Timber

internal object CandidateReadings {
    const val ASSET = "handwriting/pinyin.tsv"

    @Volatile private var table: CandidateReadingTable? = null

    /** Called on a worker only when annotations are enabled. Publish a complete table in one step. */
    @Synchronized
    fun preload() {
        if (table != null) return
        try {
            table = appContext.assets.open(ASSET).bufferedReader().useLines(::CandidateReadingTable)
        } catch (e: IOException) {
            Timber.w(e, "Candidate pinyin table unavailable")
        }
    }

    /** One slot per Unicode code point, even during warm-up. Never wait for a load from view binding. */
    fun of(text: String): List<String> =
        table?.of(text) ?: Collections.nCopies(text.codePointCount(0, text.length), "")
}

internal class CandidateReadingTable(lines: Sequence<String>) {
    // The handwriting Map<Char, String> skips supplementary characters. Keep them in a
    // sparse side table and share the ~1,300 distinct syllables across all 26,000+ rows.
    private val bmp = arrayOfNulls<String>(0xa000 - 0x3000)
    private val supplementary = HashMap<Int, String>()

    init {
        val syllables = HashMap<String, String>()
        for (line in lines) {
            if (line.isEmpty()) continue
            val cp = line.codePointAt(0)
            val tab = Character.charCount(cp)
            if (line.length <= tab + 1 || line[tab] != '\t') continue
            val reading = line.substring(tab + 1)
            val shared = syllables.getOrPut(reading) { reading }
            when (cp) {
                0x3007, in 0x3400..0x9fff -> bmp[cp - 0x3000] = shared
                in 0x20000..0x323af -> supplementary[cp] = shared
            }
        }
    }

    fun of(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val result = ArrayList<String>(text.length)
        var offset = 0
        while (offset < text.length) {
            val cp = text.codePointAt(offset)
            val reading = when (cp) {
                in 0x3000..0x9fff -> bmp[cp - 0x3000]?.let { contextual(text, offset, it) }
                in 0x20000..0x323af -> supplementary[cp]
                else -> null
            }
            result.add(reading.orEmpty())
            offset += Character.charCount(cp)
        }
        return result
    }

    // The asset supplies just one reading per character. Resolve common polyphones and
    // neutral tones within the visible candidate only, without consulting the input engine.
    private fun contextual(text: String, offset: Int, primary: String): String {
        val before = if (offset > 0) text[offset - 1] else '\u0000'
        val after = if (offset < text.lastIndex) text[offset + 1] else '\u0000'
        when (text[offset]) {
            '行' -> {
                if (before in "银銀") return "háng"
                if (before in "旅飞飛发發执執步运運进進" || after in "动動政走为為") return "xíng"
                if (before in "各同内內外排" || after in "业業家长長列情规規话話号號") return "háng"
            }
            '重' -> if (before !in "隆尊" && after in "庆慶新复複叠疊来來建启啟播组組生返逢温溫阳陽现現写寫试試读讀做演回") return "chóng"
            '长', '長' -> {
                if (after in "大高辈輩官者相进進老出肉" ||
                    before in "生增成部校队隊院市局会會师師家站行组組县縣村班厅廳首船兄团團助酋") return "zhǎng"
                return "cháng"
            }
            '乐', '樂' -> if (before in "音声聲奏弦管器曲古民军軍" || after in "器队隊团團谱譜章曲坛壇手理") return "yuè"
            '曲' -> if (before in "歌乐樂作名舞戏戲夜" || after in "谱譜调調") return "qǔ"
            '为', '為', '爲' -> {
                if (before in "华華认認成作行以身") return "wéi"
                if (before != '因' && after !in "了何什谁誰你我他她它您此国國") return "wéi"
            }
            '还', '還' -> if (after in "钱錢款债債书書原给給手击擊" || before in "归歸偿償奉退") return "huán"
            '好' -> if (before in "爱愛喜偏" || after in "奇客胜勝色") return "hào"
            '都' -> if (before in "首成" || after in "市城") return "dū"
            '了' -> if (before in "不知" || text == "明了" || before !in "为為爲" && after in "解结結断斷得") return "liǎo"
            '得' -> if (before in "觉覺记記懂值显顯看听聽说說跑做吃写寫过過变變舍捨") return "de"
            '觉', '覺' -> if (before in "睡午一懒懶") return "jiào"
            '着', '著' -> {
                if (after in "急火凉涼迷魔" || before in "睡点點") return "zháo"
                if (after in "装裝手眼重陆陸") return "zhuó"
                if (before in "看听聽跟笑拿带帶说說走") return "zhe"
            }
            '发' -> if (before in "头理短长白黑卷染美秀假" || after in "型丝色廊夹") return "fà"
            '调', '調' -> if (after in "整节節试試控配皮解和味音") return "tiáo"
            '弹', '彈' -> if (after in "琴奏唱吉钢鋼性跳" || before in "反回") return "tán"
            '处', '處' -> if (after in "理于於置罚罰分境事世" || before in "相共") return "chǔ"
            '便' -> if (after == '宜') return "pián"
            '会', '會' -> if (after in "计計") return "kuài"
            '藏' -> if (before !in "隐隱" && (before == '西' || after in "族语語文区區传傳")) return "zàng"
            '应', '應' -> if (before in "反对對回适適效响響顺順感答供相" || after in "用付聘试試急变變战戰邀答对對") return "yìng"
            '厦', '廈' -> if (after in "门門") return "xià"
            '六' -> if (after == '安') return "lù"
            '似' -> if (after != '的') return "sì"
            '漂' -> if (after == '亮') return "piào"
            '干' -> if (after in "净淨燥杯扰擾涉旱脆粮糧" || before in "饼餅晒曬烘") return "gān"
            '兴', '興' -> if (before == '高' || after == '趣') return "xìng"
            '们', '們' -> return "men"
            '吗', '嗎' -> return "ma"
            '嘛' -> if (before != '干' && before != '幹') return "ma"
            '吧' -> if (before !in "酒网網贴貼" && after !in "台臺主") return "ba"
        }
        return primary
    }
}
