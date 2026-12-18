// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/** Keep contextual data out of cold dictionary construction and non-ambiguous input. */
internal object ReadingContext {
    fun preferred(exact: List<String>, previous: String): String? {
        val tail = previous.trimEnd { it.isWhitespace() || it in 'a'..'z' || it == '\'' }
        var longest = 0
        var preferred: String? = null
        for (word in exact) {
            for (context in collocations[word].orEmpty()) {
                if (context.length > longest && tail.endsWith(context)) {
                    longest = context.length
                    preferred = word
                }
            }
        }
        return preferred
    }

    // Only break ties among attested words with identical complete input.
    private val collocations = mapOf(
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
