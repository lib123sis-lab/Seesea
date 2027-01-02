// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Keep contextual data out of cold dictionary construction and non-ambiguous input. */
internal object ReadingContext {
    private val ambiguous = mapOf(
        "jian" to ("见" to "吉安"), "xian" to ("先" to "西安"), "luan" to ("乱" to "六安"),
        "kuan" to ("款" to "酷安"), "bian" to ("边" to "彼岸"), "jie" to ("接" to "饥饿"),
        "yue" to ("月" to "余额")
    )

    fun syllableHead(code: String, choices: List<String>, repeated: String?, previous: String?): String? {
        if (repeated != null && repeated in choices) return repeated
        if (code == "a" && choices.firstOrNull() == "安" && "啊" in choices) return "啊"
        val (single, phrase) = ambiguous[code] ?: return null
        if (choices.firstOrNull() != phrase || single !in choices) return null
        val tail = previous.orEmpty().removeSuffix(code).trimEnd(' ')
        val cues = when (phrase) {
            "西安", "吉安", "六安" -> listOf("去", "到", "回", "在", "从", "前往", "陕西", "江西", "安徽")
            "余额" -> listOf("查询", "剩余", "账户", "可用", "查看")
            "酷安" -> listOf("打开", "下载", "上")
            "彼岸" -> listOf("到达", "理想的", "抵达")
            else -> listOf("感到", "忍受", "十分", "陷入")
        }
        return if (cues.any(tail::endsWith)) null else single
    }

    fun tail(previous: String): String =
        previous.substringAfterLast('\n').substringAfterLast('\r')
            .trimEnd { it == ' ' || it in 'a'..'z' || it in 'A'..'Z' || it == '\'' }
            .trimEnd { it == ' ' || it in "：:《“「" }

    fun cueLength(word: String, tail: String): Int {
        var longest = 0
        for (cue in collocations[word] ?: return 0)
            if (cue.length > longest && tail.endsWith(cue)) longest = cue.length
        return longest
    }

    fun fitsComplement(word: String, previous: String?): Boolean {
        if (previous.isNullOrBlank()) return true
        val prefix = tail(previous)
        return prefix.isEmpty() || prefix.last() in "，。！？、,!?；" ||
            prefix.endsWith("还是") || prefix.endsWith("一直") || prefix.endsWith("怎么也") ||
            cueLength(word, prefix) > 0
    }

    fun preferred(exact: List<String>, previous: String): String? {
        val tail = tail(previous)
        var longest = 0
        var preferred: String? = null
        for (word in exact) {
            val length = cueLength(word, tail)
            if (length > longest) {
                longest = length
                preferred = word
            }
        }
        return preferred
    }

    /** Only reorder words already confirmed by both indexes. Full spelling keeps its own order. */
    fun initialLeader(code: String, first: String, second: String, previous: String?): String {
        if (code.length !in 4..6 || code.any { it !in 'a'..'z' || it in "aeiouv" }) return first
        if (!previous.isNullOrBlank()) preferred(listOf(first, second), previous)?.let { return it }
        return if (code == "bbzl" && first == "绷不住了" && second == "蚌埠住了") second else first
    }

    fun orderedPair(code: String, words: List<String>, previous: String?, learned: String?): List<String> {
        if (words.size != 2) return words
        val first = learned ?: if (code == "nani" && !previous.isNullOrBlank())
            preferred(words, previous) else initialLeader(code, words[0], words[1], previous)
        return if (first == words[1]) listOf(first, words[0]) else words
    }

    // When the native page has not arrived yet, defer a correction if a competing
    // interpretation has sentence support. The full page resolves the actual alternatives.
    fun allowEarlyParticle(code: String, previous: String?): Boolean =
        code != "nsni" || previous.isNullOrBlank() || preferred(particleRivals, previous) == null

    private val particleRivals = listOf("能顺利", "耐受力")

    /** A slipped key before an intact pronoun is stronger than an unsupported fuzzy split.
     * An attested reading or a fitting context still wins. Never manufacture a commit ticket. */
    fun preferNeighbor(head: String, alternative: String, previous: String?): Boolean {
        if (head == alternative || head.isEmpty() || head.any { it !in '㐀'..'鿿' }) return false
        if (previous.isNullOrBlank()) return true
        val prefix = tail(previous)
        return cueLength(head, prefix) <= cueLength(alternative, prefix)
    }

    // Break ties only among attested choices for this input. Never generate a new word.
    private val collocations = mapOf(
        "绷不住了" to listOf("实在", "真的", "眼泪", "情绪", "终于", "再也", "快要"),
        "蚌埠住了" to listOf("笑死", "哈哈", "这个梗", "弹幕"),
        "耐受力" to listOf("提高", "增强", "药物", "身体的", "皮肤的", "心理"),
        "能顺利" to listOf("希望", "祝你", "争取", "一定", "这样就", "确保"),
        "打不出" to listOf("这个字", "输入法", "拼音", "键盘", "符号"),
        "听不懂" to listOf("外语", "方言", "完全"),
        "找不到" to listOf("文件", "东西", "哪里都"),
        "纳尼" to listOf("惊呼", "大喊", "脱口而出", "日语里的", "日语的"),
        "那你" to listOf("好吧，", "好的，", "行，", "对了，"),
        "卧铺" to listOf("火车", "列车", "夜班车", "长途汽车", "硬座换", "改签成"),
        "夜曲" to listOf("肖邦", "钢琴", "周杰伦的"),
        "三文鱼" to listOf("爱吃", "想吃", "来份", "一份", "刺身", "进口", "新鲜的", "点一份", "买点", "生吃"),
        "上万元" to listOf("花了", "价值", "损失", "售价", "高达", "总价", "节省了", "每月", "预算", "报价", "花费", "合计"),
        "津津有味" to listOf("吃得", "看得", "听得", "读得", "讲得"),
        "经济业务" to listOf("这笔", "每笔", "会计处理", "记录这笔"),
        "会议室" to listOf("预约", "开会去", "预订", "走进", "一号", "借用", "腾出", "订个", "进入"),
        "湖一师" to listOf("考上", "报考", "就读于", "毕业于", "录取到", "考进", "就读"),
        "产品介绍" to listOf("查看", "阅读", "一份", "这份"),
        "查理九世" to listOf("小说", "看完", "读完", "这本", "重读", "这套书"),
        "支付宝" to listOf("打开", "使用", "用", "转到"),
        "芥末" to listOf("蘸点", "加点", "挤点", "少放"),
        "结膜" to listOf("眼球", "眼部", "检查眼", "眼睑"),
        "纪念" to listOf("为了", "值得", "以此", "隆重", "表示"),
        "几年" to listOf("最近", "过去", "前", "这", "再过", "好", "等了"),
        "纪年" to listOf("干支", "公元", "年号"),
        "静安" to listOf("上海", "上海市", "南京西路", "上海的"),
        "收益" to listOf("投资", "年度", "预期", "理财", "净"),
        "受益" to listOf("从中", "终身", "让学生", "直接"),
        "合适" to listOf("非常", "比较", "不太", "最", "正"),
        "核实" to listOf("请", "进一步", "调查", "需要", "逐一"),
        "何时" to listOf("不知", "究竟", "定于", "将于"),
        "再见" to listOf("明天", "下次", "有缘", "回头"),
        "在建" to listOf("目前仍", "目前还", "仍然"),
        "市区" to listOf("开往", "到达", "返回", "进入"),
        "失去" to listOf("即将", "已经", "不能", "害怕"),
        "诗句" to listOf("优美的", "动人的", "引用", "古典"),
        "时局" to listOf("当前", "动荡的", "分析"),
        "会议" to listOf("参加", "召开", "出席", "视频", "线上", "组织", "主持"),
        "回忆" to listOf("美好的", "勾起", "童年", "共同的", "留下了美好"),
        "事实" to listOf("尊重", "客观", "基本", "不争的", "查明"),
        "实施" to listOf("组织", "开始", "具体", "正式", "全面", "推动"),
        "微信" to listOf("发个", "加个", "添加", "登录", "打开", "给我发", "扫一下"),
        "威信" to listOf("树立", "维护", "失去", "享有很高的", "提高自己的"),
        "华为" to listOf("我用的是", "购买", "换成", "升级到", "一台"),
        "化为" to listOf("转", "融", "将压力", "让梦想", "把悲痛"),
        "研究" to listOf("深入", "进行", "从事", "科学", "正在", "学术"),
        "烟酒" to listOf("戒掉", "远离", "不沾", "销售"),
        "行业" to listOf("这个", "互联网", "整个", "新兴", "从事的"),
        "银行" to listOf("去", "附近的", "商业", "中央", "工商", "农业"),
        "权利" to listOf("享有的", "享有", "合法", "公民的", "维护自己的"),
        "权力" to listOf("行使", "行使的", "国家", "掌握", "行政"),
        "全力" to listOf("尽", "竭尽", "用尽", "拼尽", "使出", "一定会", "我们会", "我会", "将会"),
        "事件" to listOf("突发", "这次", "这起", "重大", "历史", "安全"),
        "实践" to listOf("联系", "付诸", "社会", "理论与", "进行"),
        "时间" to listOf("现在是", "什么", "需要多长", "节省", "没有", "会议", "预约", "出发", "到达", "开放"),
        "共识" to listOf("达成", "形成", "取得"),
        "公示" to listOf("名单", "进行", "予以", "招聘结果", "录取结果", "评审结果"),
        "公式" to listOf("数学", "计算", "代入", "推导"),
        "试试" to listOf("想", "可以", "不妨", "让我"),
        "床单" to listOf("换洗", "铺好", "换个", "洗完", "晒晒"),
        "传递" to listOf("继续", "向下", "相互"),
        "联系" to listOf("保持", "取得", "主动", "及时"),
        "练习" to listOf("反复", "坚持", "口语", "听力"),
        "反应" to listOf("化学", "过敏", "产生", "不良"),
        "反映" to listOf("如实", "真实", "客观"),
        "地址" to listOf("收货", "填写", "详细", "邮寄", "家庭"),
        "地质" to listOf("工程", "研究", "区域", "水文"),
        "意义" to listOf("重要", "深远", "实际", "特殊"),
        "意见" to listOf("征求", "听取", "修改", "提出宝贵"),
        "一件" to listOf("还有", "买了", "最后", "再来"),
        "公园" to listOf("森林", "湿地", "逛", "城市"),
        "公元" to listOf("始建于", "约在", "建于"),
        "视界" to listOf("黑洞", "事件"),
        "时节" to listOf("清明", "这个", "丰收"),
        "反感" to listOf("令人", "非常", "特别", "感到", "很"),
        "异议" to listOf("提出", "没有", "表示", "有无")
    )
}
