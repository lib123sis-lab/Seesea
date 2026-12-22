/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.ranking

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy

import android.content.Context
import org.fcitx.fcitx5.android.data.telemetry.InputTelemetry
import org.fcitx.fcitx5.android.core.candidates.CandidateRanker
import org.fcitx.fcitx5.android.core.candidates.CandidateRankerRegistry

/**
 * Item B: the ranking kernel the 26-key candidate layer calls for every SENTENCE/PREFIX candidate.
 *
 * The candidate layer only asks one question — `score(preedit, text)` — and keeps the engine order
 * when the injected ranker is null, throws or returns a non-finite value. Implementations therefore
 * must be side-effect free apart from their collaborators ([ContextScorer], [UserCandidateRanker]),
 * and must never throw for ordinary text.
 *
 * ```
 * score = 0.45 * logFrequency(word)   // 0 when the frequency is unknown
 *       + 0.25 * context              // 0 without a previous text or a disabled scorer
 *       + 0.20 * memoryBoost          // personal usage, 0 before anything was learned
 *       + 0.10 * lengthPrior          // two-character words > three-character > single char
 *       + 0.35 exact coverage         // readings cover the typed run exactly
 *       + alignmentPenalty            // fuzzy keeps its small penalty, misaligned gets -1
 *       + rarePenalty                 // -5 for a single-character 生僻字
 * ```
 *
 * The rare-character penalty lives here (not in the caller) so the wiring layer needs no extra
 * branch, and so it is covered by the JVM tests.
 */
class DefaultCandidateRanker(
    private val contextScorer: ContextScorer? = null,
    private val memory: UserCandidateRanker? = null,
    private val frequencyOf: ((String) -> Double)? = null,
    private val alignment: (String, String) -> Double = { input, word ->
        SyllableAligner.rankingPenalty(input, word)
    },
    private val clock: () -> Long = System::currentTimeMillis,
    /**
     * Item「输入统计闭环进排序」: read-only per-layer prior from
     * [org.fcitx.fcitx5.android.data.telemetry.InputTelemetry.feedbackRanker]. `0.0` without data.
     * The wiring layer must not pass a writer: the prior is a pure function of the local counts.
     */
    private val telemetryPrior: (layer: String) -> Double = { 0.0 },
    /**
     * Optional per-position prior used by [scoreAt]; the plain [score] contract has no position, so
     * callers that know the engine index of a candidate get the sharper signal by calling it.
     */
    private val telemetryPositionPrior: (layer: String, position: Int) -> Double = { _, _ -> 0.0 },
    /** Master switch (`candidate_enhancements/telemetry_ranking`); `false` zeroes both terms. */
    private val telemetryEnabled: () -> Boolean = { true },
    /**
     * Item「口语短语优先」: true for words in the hand-curated
     * [CommonPhrases] table. Nonsense bigrams that share a reading (灯灯/虹鲍/扑淘) otherwise beat
     * the phrase the user meant (等等/红包/葡萄), and the frequency proxy cannot tell them apart.
     */
    private val phraseWords: (String) -> Boolean = { word -> CommonPhrases.contains(word) },
) : CandidateRanker {

    /**
     * Layer name the telemetry terms are evaluated for. `SENTENCE` is the layer the candidate strip
     * ranks by default; the service may switch it to `ENGINE` for 26-key pages via
     * [updateTelemetryLayer].
     */
    @Volatile
    var telemetryLayer: String = LAYER_SENTENCE

    /** Point the telemetry terms at another layer (e.g. `ENGINE` for a plain 26-key page). */
    fun updateTelemetryLayer(layer: String) {
        telemetryLayer = layer
    }

    /**
     * Text committed before the live composition, used by the context term.
     *
     * [CandidateRanker.score] only receives the preedit and the candidate, so whoever knows the
     * preceding text (the service or the candidate layer) publishes it here. `null`/blank keeps the
     * context term at `0`, which is exactly the no-signal behaviour the strip expects.
     */
    @Volatile
    var previousText: String? = null

    /** Publish the text committed before the current composition. */
    fun updatePreviousText(text: String?) {
        previousText = text?.takeIf { it.isNotBlank() }
    }

    override fun score(preedit: String, text: String): Double {
        if (text.isEmpty()) return 0.0
        val now = clock()
        val total = WEIGHT_FREQUENCY * frequencyTerm(text) +
            WEIGHT_CONTEXT * contextTerm(previousText, text) +
            WEIGHT_MEMORY * memoryTerm(text, preedit, now) +
            WEIGHT_LENGTH * lengthTerm(text) +
            alignmentTerm(preedit, text) +
            rarePenalty(text) +
            telemetryTerm() +
            phraseBonus(text) +
            singleKeyLengthTerm(preedit, text)
        return if (total.isFinite()) total else 0.0
    }

    /** [PHRASE_BONUS] for a curated colloquial phrase, `0` for everything else. */
    fun phraseBonus(word: String): Double =
        if (runCatching { phraseWords(word) }.getOrDefault(false)) PHRASE_BONUS else 0.0

    /**
     * 单键输入时先给字、后给词：`k` 这类一键前缀既可以出「可」也可以出「昆明/快手/肯德基」，
     * 而主流输入法在只按了一个键时以单字为主。两键及以上不介入（两字词本来就该优先）。
     */
    private fun singleKeyLengthTerm(preedit: String, text: String): Double {
        val significant = preedit.count { it.isLetterOrDigit() }
        if (significant != 1) return 0.0
        return when (text.length) {
            1 -> SINGLE_KEY_CHAR_BONUS
            2 -> SINGLE_KEY_TWO_CHAR_TERM
            else -> SINGLE_KEY_LONG_TERM
        }
    }

    /**
     * [score] plus the per-position telemetry prior for a candidate at 0-based engine index
     * [position]. Both telemetry terms share [MAX_TELEMETRY_PRIOR] as bound, so the feedback can
     * only reorder near-ties and never overrides the frequency/context/alignment terms.
     */
    fun scoreAt(preedit: String, text: String, position: Int): Double {
        val base = score(preedit, text)
        val total = base + telemetryPositionTerm(position)
        return if (total.isFinite()) total else base
    }

    /** Layer-wide telemetry prior, bounded by [MAX_TELEMETRY_PRIOR]; `0.0` when there is no data. */
    fun telemetryTerm(): Double = telemetryTerm(telemetryLayer)

    /** Layer-wide telemetry prior for an explicit layer, bounded by [MAX_TELEMETRY_PRIOR]. */
    fun telemetryTerm(layer: String): Double {
        if (!telemetryEnabled()) return 0.0
        val prior = runCatching { telemetryPrior(layer) }.getOrDefault(0.0)
        if (!prior.isFinite()) return 0.0
        return prior.coerceIn(-MAX_TELEMETRY_PRIOR, MAX_TELEMETRY_PRIOR)
    }

    /** Per-position telemetry prior, bounded by [MAX_TELEMETRY_PRIOR]; `0.0` without data. */
    fun telemetryPositionTerm(position: Int): Double {
        if (!telemetryEnabled() || position < 0) return 0.0
        val prior = runCatching { telemetryPositionPrior(telemetryLayer, position) }.getOrDefault(0.0)
        if (!prior.isFinite()) return 0.0
        return prior.coerceIn(-MAX_TELEMETRY_PRIOR, MAX_TELEMETRY_PRIOR)
    }

    /** `ln(1 + count) / ln(1 + 1_000_000)`, `0` when the frequency is unknown. */
    fun frequencyTerm(word: String): Double {
        val count = frequencyOf?.invoke(word) ?: return 0.0
        if (!count.isFinite() || count <= 0.0) return 0.0
        return (Math.log1p(count) / FREQUENCY_LOG_SCALE).coerceIn(0.0, 1.0)
    }

    /** Context bonus normalised to `0..1`; `0` when there is no usable context. */
    fun contextTerm(previous: String?, word: String): Double {
        val scorer = contextScorer ?: return 0.0
        if (!scorer.enabled || !scorer.hasModel) return 0.0
        if (previous.isNullOrBlank()) return 0.0
        val bonus = runCatching { scorer.score(previous, word) }.getOrDefault(0.0)
        if (!bonus.isFinite() || bonus <= 0.0) return 0.0
        return (bonus / ContextScorer.MAX_BONUS).coerceIn(0.0, 1.0)
    }

    /** Personal usage for the current preedit, normalised to `0..1`. */
    fun memoryTerm(word: String, code: String, nowMs: Long): Double {
        val ranker = memory ?: return 0.0
        val boost = runCatching { ranker.boost(word, code, nowMs) }.getOrDefault(0.0)
        if (!boost.isFinite() || boost <= 0.0) return 0.0
        return (boost / UserCandidateRanker.MAX_BOOST).coerceIn(0.0, 1.0)
    }

    /** 1.0 for two-character words, 0.75 for three, 0.35 for a single character, 0.5 for four. */
    fun lengthTerm(word: String): Double {
        val count = word.codePointCount(0, word.length)
        return when (count) {
            2 -> 1.0
            3 -> 0.75
            1 -> 0.35
            4 -> 0.5
            else -> 0.25
        }
    }

    /** Syllable alignment; `0` for a blank preedit because there is nothing to align against. */
    /**
     * Exact coverage is what the user typed, so it leads; a fuzzy match keeps its small penalty;
     * a candidate whose readings cannot cover the typed run is pushed behind both.
     *
     * `-1.0` for a misaligned word (readings known but not covering the run), `0.35` when the
     * alignment is exact, the alignment penalty itself for fuzzy/partial matches.
     */
    fun alignmentTerm(input: String, word: String): Double {
        if (input.isBlank()) return 0.0
        val penalty = runCatching { alignment(input, word) }
            .getOrDefault(SyllableAligner.UNKNOWN_READING)
        if (!penalty.isFinite()) return SyllableAligner.UNKNOWN_READING
        return when {
            penalty > 0.0 -> 0.0
            penalty == 0.0 -> ALIGNED_BONUS
            penalty <= SyllableAligner.MISALIGNED -> UNALIGNED_TERM
            else -> penalty
        }
    }

    /** `-5.0` for a single-character 生僻字, `0` otherwise (see [isRare]). */
    fun rarePenalty(word: String): Double = if (isRare(word)) RARE_PENALTY else 0.0

    companion object {
        const val WEIGHT_FREQUENCY = 0.45
        const val WEIGHT_CONTEXT = 0.25
        const val WEIGHT_MEMORY = 0.20
        const val WEIGHT_LENGTH = 0.10

        /** Item B: a single rare character loses every tie and then some. */
        const val RARE_PENALTY = -5.0

        /** Bonus for a candidate whose readings cover the typed run exactly. */
        const val ALIGNED_BONUS = 0.35

        /**
         * Curated-phrase bonus. Large enough to lift 等等/红包/葡萄糖-style entries above the
         * coincidental two-character bigrams of the engine dictionary, small enough that it never
         * outranks an exact personal/context hit on its own.
         */
        const val PHRASE_BONUS = 0.22

        /** Term for a candidate whose readings cannot cover the typed run at all. */
        const val UNALIGNED_TERM = -1.0

        /** `ln(1 + 1_000_000)`, the normaliser for the frequency term. */
        val FREQUENCY_LOG_SCALE: Double = Math.log1p(1_000_000.0)

        /** 单键（一个字母/数字）时单字的加成；主流输入法在只按一键时以字为主。 */
        const val SINGLE_KEY_CHAR_BONUS = 0.30

        /** 单键时两字词的轻微代价：仍可出现，但不该挤掉单字。 */
        const val SINGLE_KEY_TWO_CHAR_TERM = -0.05

        /** 单键时三字及以上词的代价，避免「k」整屏都是长词。 */
        const val SINGLE_KEY_LONG_TERM = -0.25

        /** Hard bound on the telemetry-based terms, both layer-wide and per position. */
        const val MAX_TELEMETRY_PRIOR = 0.15

        /** Default telemetry layer: the整句 candidate layer the 26-key strip ranks. */
        const val LAYER_SENTENCE = "SENTENCE"

        /** Plain engine layer, for 26-key pages that rank raw engine candidates. */
        const val LAYER_ENGINE = "ENGINE"
    }
}

/**
 * Item B: one-shot installer for [CandidateRankerRegistry].
 *
 * The application startup path calls [install] once on a worker thread (after the candidate warmup)
 * so the strip starts ranking with context and personal usage; until then the registry stays null
 * and the strip keeps the engine order. Failures never propagate: a missing bigram model or an
 * unreadable usage file simply leaves that term at zero.
 */
object InstalledCandidateRanker {

    @Volatile
    private var installed: DefaultCandidateRanker? = null

    /** Build and publish the ranker; safe to call more than once. */
    fun install(appContext: Context): DefaultCandidateRanker {
        val scorer = runCatching { ContextScorerLoader.open(appContext) }.getOrNull()
        val memory = runCatching { UserCandidateRanker.get(appContext) }.getOrNull()
        // 九键「学习式模糊音」: the pairs the user keeps correcting are no longer charged the
        // alignment penalty. A null provider (no SharedPreferences yet) keeps plain alignment.
        val policy = CorrectionPolicy.read(appContext)
        val fuzzyWeight = if (policy.automatic && policy.mask != 0)
            runCatching { FuzzyPreference.get(appContext) }.getOrNull()?.weightProvider() else null
        // Item「输入统计闭环进排序」: the local commit log becomes a tiny per-layer prior. It is
        // read lazily (the ring keeps growing while the user types) and never writes anything.
        val telemetry = runCatching { InputTelemetry.get(appContext) }.getOrNull()
        val ranker = DefaultCandidateRanker(
            contextScorer = scorer,
            memory = memory,
            alignment = { input, word -> SyllableAligner.rankingPenalty(input, word, fuzzyWeight = fuzzyWeight) },
            telemetryPrior = { layer -> telemetry?.feedbackRanker()?.prior(layer) ?: 0.0 },
            telemetryPositionPrior = { layer, position ->
                telemetry?.feedbackRanker()?.positionPrior(layer, position) ?: 0.0
            },
            telemetryEnabled = { TelemetryRankingPreference.enabled(appContext) },
        )
        installed = ranker
        CandidateRankerRegistry.ranker = ranker
        return ranker
    }

    /** The ranker currently published, for the service to push [DefaultCandidateRanker.previousText]. */
    fun current(): DefaultCandidateRanker? = installed

    /** Publish the text committed before the current composition, if a ranker is installed. */
    fun updatePreviousText(text: String?) {
        installed?.updatePreviousText(text)
    }

    /** Remove the ranker (tests, or shutting a keyboard view down). */
    fun uninstall() {
        CandidateRankerRegistry.ranker = null
        installed = null
    }
}

/**
 * Item B: rare-single-character gate.
 *
 * The 26-key strip may surface an obscure character next to a common word (`hangzhou` -> `含`).
 * [DefaultCandidateRanker] penalises such a candidate by [DefaultCandidateRanker.RARE_PENALTY];
 * callers that want to drop it outright can ask this directly. Words of two or more characters and
 * non-CJK text are never rare here (Latin runs are the caller's business).
 */
fun isRare(text: String): Boolean = RareCharacters.isRare(text)

/** Implementation detail of [isRare]: a 3500 character common set derived from the jieba asset. */
internal object RareCharacters {

    /**
     * The 3500 most widespread characters of `assets/ranking/jieba-pos.tsv` (jieba `dict.txt`, MIT):
     * ranked by the number of distinct words they appear in, ties broken by summed word frequency.
     * Counting distinct words (rather than raw frequency) drops the handful of mojibake characters in
     * that asset, which only ever occur in one broken entry.
     *
     * The set is intentionally broad: a character only counts as rare when it never shows up among
     * the most widespread ones, so a common character is not dropped by mistake.
     */
    private const val COMMON_3500: String =
        "一大不人子中国家学生山地天上心性水十三出长小有下会主年头文行动化发分高军无门海公西二自部道力成气法事区民机南口名工多体第日外两业开里安金马手明市制王理东新用来战电政物面平方意本后老北重城路石万" +
        "合义四声风尔入数白量五斯通教光流时作者利相产江经点河为花身清定得然于全前起儿可同内火进华黄红加场好队张实情特交代正度世色打线李员几林克拉说过期书车亚关信兵个之神见院美权品师州古建武空立放回处当" +
        "太官百商德阳以位报台士八眼原总传死星木湖联器对种汉变布所土应运转周到着元县千落能级命言半任常基管比解热间保集干语龙科计反病如治程党农调团局罗要知话女游击青和次委收深失六向务感朝复目取铁而资结质" +
        "史英爱血尼形接达论难装观巴此府指连鱼球表月社首受边精率飞乐导药防陈在省族条选带思节余沙是想先专住价远视九看米京强界步格满七云田直式何单势营房领客杨宗玉波系司亲容派黑油造功居宝层刘草兰称真字息夫" +
        "招密统议走求图证宫音卫酒从少近校办片兴伤园礼胡非令核乱去现使提活共考争约双维射角别类举包服冲毛养皮孙各记职件皇料志照素轻杀桥费楼组笑型极望断列胜修银细章奇苦的其样号底查钱陆绝岛洋守等将改备根网" +
        "足富独苏惊树刀夜叶异毒散决术济广推初存食香阿班衣祖问增参算值整支纪标致破镇弹劳印船画剧春救曲灵果听编引洲试切航封排敌野酸这段育群低离倒状赛脚堂沉假宁恶纳那由设积创护案承抗景升压架微哥临额威福端" +
        "盘告源消效攻送配征温板顺厂吉都规该帝投境喜差藏室销退岁朱吴归笔炮松伯没历必众属快象影降害留念预味矿冷牛甲阴最展给至具许随严写演急母肉馆划早察识艺审呼痛探枪轮了就及才持示往股村户闻激败菜货钟恩盛" +
        "智怒烟徐乌革响易脸尽医刻紧助超宣贵顾洪茶届齐雨骨托叫像施斗环范协座街背词谈良评险警博索谷荣厚岩雅际速律未织站乡旅待止免友欧换牌减奖歌谢横卷麻丁鲁今便题除左围故父依掌鲜录臣洞脑静罪佛绿丽哈准负态" +
        "监昌普测停康宋顶永雄杂庆补载唐耳雷圆丹虚秦寒因并做技觉例益练阵楚遗亮陵岸短折亡疑翻款坦圣私庄扬梁冰伦只候项置越习优财执久夏剑述季湾票旧彩牙店秋汇瓦峰谋赵暴再责模获右邦港娘典饭禁刺蒙怀顿脱雪君拜" +
        "丝忠隐液竹敬奥塞研采注检限略材晚宜简块输植登诗暗伊旗掉染透灯聚珠徒剂摩梅荒振据认构批若央讲丰怪爷诸软犯戏舞逃厅珍卡豪浮被更显突终坐男判烈固追危缺屋借烧震川役休鼓盟森乘壁壮脉税缘盐尾贝炎完每吃确" +
        "请域席适策继份善充坚错买督互移墙闭婚延莫迹纸铺钢阻偏潮柱淡祥塔磁舍腾我把则占供答欢含献控侧露殿卖吸序繁袁夺购迫岭尊盖刑孔粉裁隆洛虎虫残裂迷胆闲泰尺勒仁还已始企均按著愿句读希遇妇巨针舰御仙潜套课" +
        "混库幸纯弱泥缓杯废奏婆辈贫冠锋泉灰晋麦洗牧荡葬晓井与让究副续阶忙赶穿庭迎熟付讨末径健庙殖韩猛硬伙缩莲嘉申抽镜郭池巧腹伏租浪凤眉乳弟训旁附宽困币误避粮秀灭摇崇触胞胸玩篇奋孝鬼援唱陷启桌旋默郎糖焦" +
        "坡幕灾墨稀郑肠陶堡萨枝凉卢么些即验筑乎尚担帮版秘沿姑侵嘴寻墓床访纵童奔蛋幅途捕泪跃俗岳赞渡闪鸡毁尖倍劲沟龄甘羊肥圈窗滑籍魏辞薄宇仰驾幼粗诺般拿刚诉俄靠午操坏跳奴抵润凡恐津忍倾丈阁摄违磨亭诚杜燕" +
        "氧盆惨柳餐羽宿曼曾似孩鄂喝驻妈贸融坛损订截贴讯闹梦迁鹿黎隔敏净辛译晶妙孤屈炼颜巡碎污扫忧割衰琴沈邮筹惠尘恋猎乔鸣莱们什亿怕荆挥兄介逐泽概毫稳汽遍睡播骑撤爆仪寺醒摆纺暖欲贼抢朗箭览曹弄豆荷赏袭湘" +
        "零宏寨瑞苗册戒冬肃锦辅拳堆悲刊抚愤漫狂伐肿熊凶俊耐菌疏糊捷寿贺膜篮芳锡卑逆祸他需跟须毕忽姓疗廷岗兼址桃售宪促慢码拍累奉紫忘妹铜骂佳冒祭雕饮辽叹斤貌储衡纷弃侍摸插奶湿腰症丘蓝饰赤盗迟凝邻傅勤慈溶" +
        "纤魂粒蒸宾赖丧偿豫贤拨撒辩侯凌瓜耀腔佩栏扣殷驶昏宴癌幽胶囊霸迪况扩罢培伸束络哭措挂签频涉映疾喊炸忌僧患挑绕汗尸番棉董腿旨伴趣浓恨蒋阔桂罚腐汤悬锅杭扑臂跨吐袋寄涌渔鼻仇驱丛扰涂卵堤纹奸慕畅脂肝郊" +
        "瓶辣悟辱屏箱恭姆吊胃兆吞孟茅飘稿腺赫诱斥朴尉或且辖否召授拥析跑遭搜拔虑姐抱伍署峡勇埃聘厉穴戴狗煤仿撞垂鸟愈揭轰昆脏覆滚漠慌偷扇薪浅壳柔淮滋踏杰翼债甜唤兽辨匠碑柴怨烂砖梯舒柏尿鞋喷溪浩彭疲闷肾迈" +
        "淋勃辑某渐页择距释综狐替朋绩誉唯隶绪贯惯阅扎券肩穷呆吹犹逼纲腊挺详魔扶袖叔棋燃帅埋氏档牵脊偶妃搭填弯刷亏泡坊醉塑恒匹筋牢滴叛炉榜菲堪慰诊穆猴拼洁链椅泄仆寸巷遥汪缝舱玄舌贪伪蓄蜂幻塘斑竭冯苍绵浦" +
        "衷玛很怎哪敢襄肯予抓韦竞享械剩妻亩递涨伟估艇悉仗惜乏岂烦碗劝咸返恰辉拖遣彼拦疆鉴钻尝拆凯耕剥掩冶狼歇踪杆悠恼勾耗骗驰狱雾嫁侨拓葡庸窝侠碳夸庞耶锐鹰剪惑粘儒押郁孕浆坝姿舟株翰劣畏茂艳肺摘摊爵姚冻" +
        "愧桑枯卓纱芬禅硫耻逊霞魄也己较找仅竟郡握泛障殊贡凭彻堰诏符鸿键旦泊邓哲寡赴肚顷澳祝赋吓烤猪碰陪遵廊斜碍帐锁丢艰搬灌跌纽肌夹棒晨狮惧畜枢敦椒狠悄谱齿嫩欺颈侦轴浑惩衔漆鞭钦盈夷邪诞叉萄饱咽袍顽瘦履" +
        "胎慎臭酷串漏哨磷昂鹤劫雇矩逢仓葛涵疫旱晕乙誓卧霍渗痕筒抄肖颠棚贞悦遮羞渊谭铭隙账哀爽仲浸俯氢沦绸枣滞骚啸咕拘你但却既础吨谓亦抬闯绘爹辆炒盾贷暂描陕拟添颗浙循枚俱乾削徽弦吏披捉妖挤轨贾忆弥笼娃秉" +
        "催晃扮纬抑刃娜慧滩抛狭惟聪缠罕怜谦掠敲稻辰宅砂陀隋赔歼蔡碧捐欠丑眠凑赌聊瞬嗣喀僚肢盒毅鳍佣帽卜寂竖茫潭尹廉佐蜜贩熔伞樊屠芝饥姨桐萧喻巾裤塌帘凸弊沸鄙淀巢剖诵翔桶凄痴蚕眷冀兹暑歹媚甚另瞧迅尤绍媒" +
        "努昨询趋矛稍躲励爬艘疼咬衙壤猜赢棺肤砍纠俩牲叙奈愁阀藻吻赐汝姻蛇辐欣禧漂妥扁瘤谨契扭胀绳呵墩滨玻皱铸霖炭猫酬拐菱轩嫌泌屁蓬碱宰蛮棍喇宛矮堵逝戚膀悔衫斋瓷硕谊慨溃鹏肆旺溜蓉蚀裕厦喘烛钧俞醇侄卿鼠" +
        "僵崖缔鼎衍崩叠雌愚蕴龟卸膏冤妄昭哑韵颂厢撕夕豹攀旷柯蹄刹斌赠汁焚禽勘圭宠雁榨躁薛禄褐骇榴哗栗霉弧贱蔽阮鞍拢裸薯奢弗怯懒沧诡惶帆舅驳坠戈氯娇桓诈锤浴谣淫嘲绅瑟莽魁懈驹又吧括搞乃胖颁懂践冈跪绣挡俘" +
        "邀拱卒熙朵辟挖氨携璃掘擦杖轿逻疯抖趁瑶傻禀兑珊挣颤倡吟靖阐宙坤栖丫瑜媳撰挽翁翠妨饼奠罐婴匆谐厮栽窟哄谅饶厌阙吵艾勋怖糟嘱杉娱挪剿厨惹渴甸鸦虾峻泼刮勉霜陡皖盲躯佑熬寓爪吕柜螺募搏姜棵挫焰膝虹瑰酿" +
        "沼沃雀匪峨丸傲怡琳涛诀谕辜庐帕缴酱膳裙谏萝婉烘菇讽锥铝铃逸豚毯叮杏藩窃棕胚歉凛钠喧赣仕恍囚钓髓撇谎寝倦咒跋粟屑梳衬锣祈郝沛窍炳绽扳萍崔濒佃嚣昧哺悍蒯豁骸澜憎狡茄漓芭埠虽仍够咱睛倘颇拒胁允遂嘛秒" +
        "荐拾吾瞎糕扯芙仔捧柄斩函镑渠饿郧撑煌舆脾擅鹅盼掷脆芒沪抹娶檐翅畴芦瞪坑挨罩掀嫂钉亥蹈唇膨咳晌叩甫丞擒喉晒讼昔窑炬旬婶焕帖帜卦涯壶屯坟鳞麓燥匀屡腕驼捣硅茎愉肪啡赦烹骤吼洒搁躬糯镖嚷歧晴嵌弓仑歪梨" +
        "暇蜡甩拂苯畔卤呜嘻乞亨恕钙搅蒲瞻笛橡淳沫梢兜贿厥框泳灿斧邢沽睹苇逛耸妆妓牡寇兔萼犁恳椎庶遏芽眨莎毙腑驿迦颖凳讳泣厄涡蛛琼淹阎弼茨邵琐垒挟潘皋噪痒朽怠愕汛眶椭硝礁睦巍稼苑鸽萌巫倪谬缎揽绞湛阜抒宵" +
        "晖驯漳僻孢侣煞祁亢溢诬缉丙絮蒂灼玲牒栋莉殉楷韧棠聂蚌慑隘稚岔悼莹玺垦倏栅邹擎胺缕戮舜梵孽噶烯辕筏牟脓乒俭矫乓洽渭蕾虐讥拷汴聋懦扼梧炽篡匿砾霄嘟噜疹她它谁啊吗您呈啦恢皆姊浠藕厘爸宸圳氛摔蜀俺丐煎" +
        "肴扔匈赚珞鸭煮蔬窄盯饲瞒脖旭虏掏兀铅彪琉锻捏哟庵捞垄拌蕲哎晰吁禾羲凰鹃绑舵蹲颊咖驴淘粹缅嫣枕觅盏婢炕哇裘闸蟹耽摧渝芷滥傍凿沐戟咀憾诧衢瞄谜倚嗓翊腥瑙灶妾淤侮枉昼乖裔贬陌贮呐勿棱魅姥腻詹烫沾祠焉" +
        "骡迄敞隅襟堕铲桩琢垫伽挠筷漕闽膛敛骄曙瑚斟蔗瞥宦溯蒿玫拇惕篷诛葱钾盔矶秃逾墟揖瓣捆埔楠庇窖慷呕磋鞘槐逍棘雍迭梓渤洼滇浇匣羡凹伺泻惭芜饷蚁梭沅杞饵碟蕉晤藤溅稽懿丕觑樱吭犬苔峭陋蝶弘笨酚缆嗅嫔毗臀" +
        "坞筵滤胥攒梗胧闺嘶韬馨裴涩茸馈矢妒葵祷稠琅筝绷靶窥酋鲍孵浚赎蚊浊恃肘唾皂壕褂删咚橘绒蔑醚蟠晦甬靴卯迸蕊恪擂辍迥匡汹瞿袜邸蚂柿湍阉啼俏绰锭胰耆拗噬荧锏栈疤伶叨挚惰颌勺蝗茵嘘涧贻苟懊毓渎夯冕瘾拙烷" +
        "陇秽攘寅冉剔佚蓟盎甄眩犀榆兢绥缭掇耿酰殴哧嚎疚萃磺忖烃渺珀巅炊雏黏栓澎檬侃汾淄嬉秸沓畿漱颓刁桁茉惴呢曰呀垸哩咨咐啥哼祀秩稷踢璋睁怔沔陛槽匾唉璇牺喂砸裹粑磕巩琦寰缚愣逮芯舶娥屿菩钩钊趟砌瞅浏劈陂" +
        "拚咋嗽绮淑缮耍鞑垮搂嘿膊苹岱谴郢瀑胳衮釜鲟窜嵋菊蕃娟袱徙柬扒跺粤睿匕琛坪嚼潇彝锰拈揉侗薇暮钞厕鳌簇镶澄痰斡唬羹撮敕祺娴辫骞骆缸粪敷蠡诲蓦碌喃槛鳄羌藉匙芋瞩鲨铀泵鲤譬傣蠢撼垣烁禹鸠婿霎紊醋缀倭嵩" +
        "彦啤铮榻钥蛙秭矗哉圻瞰劾碾绢摹彬炖柑蔓撬徊驸吆趴椁砥肇颐侈咧氮灸胤桨涅橙揣乍坎褶逗峙沮搓挎叭裳瘫翘俸彰咏羁漩捂熏捻睬趾惮纂搀炯眯蝇柩潼嗜诣筛幢猿禺狈廓朦剃笃肋窦垛掳婊熄蝉褪粱谌铬笙佬淌戎窒蒜嗡" +
        "箍逞琵屎瓮冢蟾缰札咯锯嫉篆茬踌躇嗦澡黛璐袄钝噗腌惫羟狄蹬酮幌掣虔蛟踱堑岚攸吱驷痪娠妊忿啷黯哮棂喽冥毋悖帷斐邱撩枷萤涝髦煽簧萎酌珈瑛诫畲唆哆苛羚氽桦橱衅醛颅庹蛔炫眺骰廖谛楹麝淞渣椿箫珑圪鱿弩圃饺" +
        "弛锄竿杠悴烙貂轧鹊镂楂谒旌沁酵拭绎褚邺猖靡跄踉孰捺陨跷掖赁绊茧蠕鲇焊笺痹壬龚镏汲菏蝌渲驭"

    private val common: Set<Char> by lazy {
        COMMON_3500.filter { it in '\u4e00'..'\u9fff' }.toHashSet()
    }

    fun isRare(text: String): Boolean {
        if (text.isEmpty()) return false
        val count = text.codePointCount(0, text.length)
        if (count != 1) return false
        val codePoint = text.codePointAt(0)
        // Supplementary CJK (extension B and later) is always rare on a phone keyboard.
        if (codePoint > 0xFFFF) return true
        val char = codePoint.toChar()
        if (char !in '\u4e00'..'\u9fff') return false
        return char !in common
    }
}

/**
 * `candidate_enhancements/telemetry_ranking` (二.1 pattern, same prefs file as
 * `context_scoring`): the master switch for the telemetry prior.
 *
 * Defaults to **on** — with no recorded events the prior is exactly `0.0`, so switching it on is a
 * no-op until the local commit log actually has evidence, and the user can still turn the whole
 * feedback loop off without losing the recorded counts.
 */
object TelemetryRankingPreference {
    /** SharedPreferences file shared with the other candidate enhancements. */
    const val PREF_FILE = "candidate_enhancements"

    /** Key the candidate layer reads; `true` means "use the telemetry prior". */
    const val PREF_KEY = "telemetry_ranking"

    fun enabled(context: Context): Boolean = context
        .getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        .getBoolean(PREF_KEY, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(PREF_KEY, enabled)
            .apply()
    }
}
