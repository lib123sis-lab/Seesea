/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

/**
 * G85：邮箱**本地部分**（`@` 前那段）的拼音姓名候选内核。
 *
 * 已有链路只做「本地部分已完整 + 域后缀」：[EmailDomainSuggestions.chips] 在 preedit 以 `@`
 * 结尾时给 `zhang@qq.com` 这类完整地址，[EmailDomainSuggestions.committedChips] 在 `@`
 * 已上屏时给裸后缀。但用户在**本地部分还没收尾**时就按了 `@`（想打 `zhangwei@`，手停在
 * `zhangwei` 就按了 `@`）时，那串只是拼音连写，到底该切成什么本地部分并不唯一，已有链路
 * 没法处理——这就是本对象补的洞。
 *
 * 本对象只回答一个问题：**`@` 前那串能按标准拼音**唯一**切分吗？**
 *
 * - 能，且至少两个音节：给出首音节与整串两种本地部分（都带 `@`，例如 `zhang` + `wei`
 *   → `zhang@`、`zhangwei@`），交给邮件域层拼后缀。
 * - 切不动、有歧义、或含任何非 `a-z` 字符：返回空表。这里**不猜**：
 *   - 有歧义就不给。`xian` 既能是 `xian`（西安/先）也能是 `xi|an`（小写名 `xian` 常被当成
 *     单音节），切法不止一种，就不替用户选。
 *   - 单音节不给。`zhang` 本身就是完整本地部分，已有链路（`zhang@` → 完整地址 / 裸后缀）
 *     已经覆盖，再给一条 `zhang@` 只是重复。
 *   - 非小写字母不给。大写只在首字母、数字/`._-`/中文都可能出现，而这些字符无法参与拼音
 *     切分；大小写要不要转、转哪一位都是猜，所以一律返回空。
 *
 * 纯 Kotlin、无 Android 依赖：单测直接跑 JVM。
 *
 * 接线 TODO（**需 G85-接入 一步**，本任务只做内核，不接线）：
 * 候选条在 `HorizontalCandidateComponent.showCandidates` 里拼邮箱 chip，两处入口：
 * `EmailDomainSuggestions.chips(preedit)`（app/src/main/java/org/fcitx/fcitx5/android/input/
 * candidates/horizontal/HorizontalCandidateComponent.kt:2479）与 `@` 已上屏时的
 * `EmailDomainSuggestions.committedChips()`（同文件 :2483）。接线时要点：
 * 1. `@` 是立即上屏的，`preedit` 为空时拿不到「`@` 前那段」。需要上屏出口
 *    （`FcitxInputMethodService.commitText`，已在那里调 `EmailDomainSuggestions.noteCommitted`）
 *    额外记住 `@` 之前最近一段字母串，再传进 [suggest]。
 * 2. [suggest] 的返回值是**本地部分**（自带 `@`），不是完整地址；拼后缀时**不能**再追加一个
 *    `@`（否则成 `zhangwei@@qq.com`）。已上屏场景下 chip 是替换而不是追加，拼接方式由接线层
 *    定：与 `EmailDomainSuggestions` 的域表做笛卡尔积时必须限总数（建议每个本地部分只配
 *    第一个域，或本地部分×域总数不超过 `EmailDomainSuggestions.MAX_DOMAINS`）。
 * 3. 接线后要有回退：本对象返回空表时保持现有行为不变（`committedChips()` 的八个裸后缀
 *    仍然出）。
 */
internal object EmailLocalSuggestions {

    /** 与 [EmailDomainSuggestions.localPart] 的 64 位上限一致（RFC 5321 本地部分上限）。 */
    const val MAX_LOCAL_LENGTH = 64

    /** 最长音节 `zhuang`/`chuang` = 6 个字母，切分窗口按它取。 */
    private const val MAX_SYLLABLE_LENGTH = 6

    /**
     * 标准汉语拼音音节表（不带声调、不含 `m`/`n`/`ng` 这类叹词音节）。
     *
     * 只收**能确定**的：表外的一律当切不动。少收一个稀有音节最坏是「不给候选」，不会给出
     * 错的；多收一个不在表里的拼法则会凭空切出错边界，所以宁可少收。
     *
     * 单字母音节 `a`/`e`/`o` 也**故意不收**：它们只在「啊/哦/呃」这类叹词里单独成音节，
     * 姓名拼音里不会出现；收进来反而会把 `zhanghua`（张华）切成 `zhang|hu|a`，让常见名字
     * 变成「切法不唯一」而被拒。同理，`i`/`u`/`v`/`n`/`m` 这些不是音节，永不收。
     */
    private val SYLLABLES: Set<String> = (
        "ai an ang ao " +
            "ba bai ban bang bao bei ben beng bi bian biao bie bin bing bo bu " +
            "pa pai pan pang pao pei pen peng pi pian piao pie pin ping po pou pu " +
            "ma mai man mang mao me mei men meng mi mian miao mie min ming miu mo mou mu " +
            "fa fan fang fei fen feng fo fou fu " +
            "da dai dan dang dao de dei deng di dia dian diao die ding diu dong dou du duan dui dun duo " +
            "ta tai tan tang tao te teng ti tian tiao tie ting tong tou tu tuan tui tun tuo " +
            "na nai nan nang nao ne nei nen neng ni nian niang niao nie nin ning niu nong nou nu nuan nue nuo nv nve " +
            "la lai lan lang lao le lei leng li lia lian liang liao lie lin ling liu lo long lou lu luan lue lun luo lv lve " +
            "ga gai gan gang gao ge gei gen geng gong gou gu gua guai guan guang gui gun guo " +
            "ka kai kan kang kao ke ken keng kong kou ku kua kuai kuan kuang kui kun kuo " +
            "ha hai han hang hao he hei hen heng hong hou hu hua huai huan huang hui hun huo " +
            "ji jia jian jiang jiao jie jin jing jiong jiu ju juan jue jun " +
            "qi qia qian qiang qiao qie qin qing qiong qiu qu quan que qun " +
            "xi xia xian xiang xiao xie xin xing xiong xiu xu xuan xue xun " +
            "zha zhai zhan zhang zhao zhe zhei zhen zheng zhi zhong zhou zhu zhua zhuai zhuan zhuang zhui zhun zhuo " +
            "cha chai chan chang chao che chen cheng chi chong chou chu chua chuai chuan chuang chui chun chuo " +
            "sha shai shan shang shao she shei shen sheng shi shou shu shua shuai shuan shuang shui shun shuo " +
            "ran rang rao re ren reng ri rong rou ru rua ruan rui run ruo " +
            "za zai zan zang zao ze zei zen zeng zi zong zou zu zuan zui zun zuo " +
            "ca cai can cang cao ce cen ceng ci cong cou cu cuan cui cun cuo " +
            "sa sai san sang sao se sen seng si song sou su suan sui sun suo " +
            "ya yan yang yao ye yi yin ying yo yong you yu yuan yue yun " +
            "wa wai wan wang wei wen weng wo wu " +
            "ei en eng er " +
            "ou"
        )
        .split(' ')
        .filter { it.isNotEmpty() }
        .toSet()

    /**
     * `@` 前那串（可带一个尾随 `@`）的本地部分候选。返回空表表示「不猜/不需要」。
     *
     * @param beforeAt 紧挨 `@` 之前的那段文本；允许自带尾随 `@`（`@` 在 26 键里是立即上屏的，
     *   调用方手里可能只有含 `@` 的整段）。
     * @return 至多两条，形如 `zhang@`、`zhangwei@`；顺序为「首音节 → 整串」。
     */
    fun suggest(beforeAt: String): List<String> {
        val syllables = syllables(beforeAt) ?: return emptyList()
        if (syllables.size < 2) return emptyList()
        return listOf(syllables.first() + "@", syllables.joinToString("") + "@").distinct()
    }

    /**
     * 把 `@` 前那串切成拼音音节；返回 `null` 表示「切不动」或「切法不唯一」。
     *
     * 切法唯一性是**整串**意义上的唯一：只要存在两种完整切分（如 `xian` = `xian` / `xi|an`），
     * 就返回 `null`，而不是挑一种更「常见」的。
     */
    fun syllables(beforeAt: String): List<String>? {
        val input = if (beforeAt.endsWith("@")) beforeAt.dropLast(1) else beforeAt
        if (input.length < 2 || input.length > MAX_LOCAL_LENGTH) return null
        if (!input.all { it in 'a'..'z' }) return null

        val n = input.length
        // memo[pos]：null = 没算过；其余为以 pos 为起点的切分统计（见 [Cell]）。
        val memo = arrayOfNulls<Cell>(n + 1)

        fun parse(pos: Int): Cell {
            if (pos == n) return Cell(count = 1, syllables = 0)
            memo[pos]?.let { return it }
            var count = 0
            var syllables = 0
            val maxLen = minOf(MAX_SYLLABLE_LENGTH, n - pos)
            for (len in 1..maxLen) {
                val piece = input.substring(pos, pos + len)
                if (piece !in SYLLABLES) continue
                val rest = parse(pos + len)
                if (rest.count == 0) continue
                val before = count
                count = minOf(2, count + rest.count)
                // 只有「截至目前唯一」时音节数才有意义；一旦出现第二种切法就作废。
                if (before == 0 && rest.count == 1) syllables = 1 + rest.syllables
            }
            val cell = Cell(count = count, syllables = if (count == 1) syllables else 0)
            memo[pos] = cell
            return cell
        }

        if (parse(0).count != 1) return null

        // 唯一路径：每步只有一个音节让「剩余部分」仍然唯一。
        val out = ArrayList<String>(n / 2)
        var pos = 0
        while (pos < n) {
            var step = 0
            val maxLen = minOf(MAX_SYLLABLE_LENGTH, n - pos)
            for (len in 1..maxLen) {
                val piece = input.substring(pos, pos + len)
                if (piece !in SYLLABLES) continue
                if (parse(pos + len).count != 1) continue
                step = len
                out += piece
                break
            }
            if (step == 0) return null
            pos += step
        }
        return out
    }

    /**
     * 一段后缀的切分统计。
     *
     * @param count 完整切分方式数，封顶 2（2 表示「不止一种」）。
     * @param syllables 当且仅当 [count] == 1 时有效：那唯一一种切法的音节数。
     */
    private class Cell(val count: Int, val syllables: Int)
}
