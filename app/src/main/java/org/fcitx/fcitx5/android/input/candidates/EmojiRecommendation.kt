// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.candidates

/**
 * G13: after a word has been committed to the editor, offer **one** emoji chip next to the
 * Chinese candidates when the word has a stable emoji association.
 *
 * Rules, in order of precedence:
 * 1. The built-in dictionary is exact-whole-word only and always wins over learned counts.
 * 2. Learned counts ([recordUsage]) only apply to words the dictionary does not know.
 * 3. A word must be at least two CJK characters: single characters and pure-English input never
 *    recommend (the caller additionally suppresses password fields and the English layout).
 * 4. The chip appears once per commit, expires after [VISIBLE_MS], and the same word is not
 *    recommended again within [COOLDOWN_MS] (rapid double commits must not flood the strip).
 *
 * The dictionary deliberately stays small and high-confidence; it is not a general emoji index.
 * Learning is a plain local counter (memory only, no text leaves the device) — no model, no
 * ranking, no substring/fuzzy matching.
 */
internal object EmojiRecommendation {

    /** Same word is not offered again within this window after it was shown once. */
    const val COOLDOWN_MS = 3_000L

    /** The chip disappears on its own if the user neither types nor taps it. */
    const val VISIBLE_MS = 8_000L

    /** Exact whole-word associations only. All keys are two or more characters. */
    internal val DICTIONARY: Map<String, String> = linkedMapOf(
        "开心" to "😄",
        "高兴" to "😊",
        "快乐" to "😄",
        "微笑" to "🙂",
        "大笑" to "😆",
        "哈哈" to "😂",
        "苦笑" to "😅",
        "偷笑" to "🤭",
        "可爱" to "🥰",
        "笑死" to "😂",
        "难过" to "😢",
        "伤心" to "💔",
        "想哭" to "😭",
        "大哭" to "😭",
        "眼泪" to "😢",
        "心碎" to "💔",
        "生气" to "😠",
        "愤怒" to "😡",
        "无语" to "😑",
        "尴尬" to "😅",
        "爱心" to "❤️",
        "爱你" to "😘",
        "喜欢" to "😍",
        "比心" to "🫰",
        "亲亲" to "😘",
        "拥抱" to "🤗",
        "玫瑰" to "🌹",
        "鲜花" to "💐",
        "点赞" to "👍",
        "厉害" to "👍",
        "优秀" to "👏",
        "加油" to "💪",
        "努力" to "💪",
        "感谢" to "🙏",
        "谢谢" to "🙏",
        "抱歉" to "🙇",
        "对不起" to "🙇",
        "再见" to "👋",
        "你好" to "👋",
        "晚安" to "😴",
        "睡觉" to "😴",
        "好梦" to "🌙",
        "困了" to "😪",
        "累了" to "😮‍💨",
        "吃饭" to "🍚",
        "好吃" to "😋",
        "美食" to "🍜",
        "咖啡" to "☕",
        "奶茶" to "🧋",
        "蛋糕" to "🍰",
        "火锅" to "🍲",
        "苹果" to "🍎",
        "西瓜" to "🍉",
        "啤酒" to "🍺",
        "干杯" to "🍻",
        "猫咪" to "🐱",
        "小狗" to "🐶",
        "猪猪" to "🐷",
        "热门" to "🔥",
        "红包" to "🧧",
        "发财" to "💰",
        "工资" to "💰",
        "买买买" to "🛍️",
        "生日" to "🎂",
        "礼物" to "🎁",
        "庆祝" to "🎉",
        "恭喜" to "🎉",
        "结婚" to "💍",
        "旅行" to "✈️",
        "旅游" to "✈️",
        "飞机" to "✈️",
        "下雨" to "☔",
        "晴天" to "☀️",
        "好冷" to "🥶",
        "好热" to "🥵",
        "生病" to "🤒",
        "医院" to "🏥",
        "打针" to "💉",
        "吃药" to "💊",
        "工作" to "💼",
        "加班" to "😩",
        "会议" to "📅",
        "学习" to "📚",
        "考试" to "📝",
        "毕业" to "🎓",
        "音乐" to "🎵",
        "唱歌" to "🎤",
        "电影" to "🎬",
        "游戏" to "🎮",
        "打球" to "🏀",
        "跑步" to "🏃",
        "健身" to "💪",
        "游泳" to "🏊",
        "下雪" to "❄️",
        "春节" to "🧧",
        "中秋" to "🌕",
        "圣诞" to "🎄",
        "新年" to "🎉",
        "月亮" to "🌙",
        "星星" to "⭐",
        "彩虹" to "🌈",
        "闪电" to "⚡",
    )

    /** One offer: the committed word and the single emoji chip for it. */
    data class Suggestion(val word: String, val emoji: String)

    /** Learned word → (emoji → count). Insertion-ordered so ties stay deterministic. */
    private val learned = LinkedHashMap<String, LinkedHashMap<String, Int>>()

    private var pending: Suggestion? = null
    private var committedAt = 0L
    private var lastShownWord = ""
    private var lastShownAt = Long.MIN_VALUE
    private var shownRecorded = false
    private var lastWord: String? = null
    private var owner = 0L
    private var movement = 0L
    private var connection: Any? = null

    /**
     * Exact whole-word recommendation. Dictionary first; learned counts only when the dictionary
     * has no entry for the word.
     */
    @Synchronized
    fun recommend(word: String?): String? {
        val key = normalize(word) ?: return null
        DICTIONARY[key]?.let { return it }
        val counts = learned[key] ?: return null
        var bestEmoji: String? = null
        var bestCount = 0
        for ((emoji, count) in counts) {
            if (count > bestCount) {
                bestEmoji = emoji
                bestCount = count
            }
        }
        return bestEmoji
    }

    /**
     * Record that the user deliberately picked [emoji] right after committing [word] from the
     * emoji panel. Only a counter; the built-in dictionary still wins in [recommend].
     */
    @Synchronized
    fun recordUsage(word: String, emoji: String) {
        val key = normalize(word) ?: return
        val glyph = emoji.trim()
        if (glyph.isEmpty()) return
        val counts = learned.getOrPut(key) { LinkedHashMap() }
        counts[glyph] = (counts[glyph] ?: 0) + 1
    }

    /**
     * The user deliberately picked [emoji] from the emoji panel right after committing a word:
     * tie the two together. Returns false when no eligible word was committed just before.
     */
    @Synchronized
    fun noteEmojiPicked(
        emoji: String,
        owner: Long = 0L,
        movement: Long = 0L,
        enabled: Boolean = true,
        allowsLearning: Boolean = true,
        nowMs: Long = now(),
        connection: Any? = null,
    ): Boolean {
        if (!enabled || !allowsLearning || owner != this.owner || movement != this.movement || connection !== this.connection ||
            nowMs - committedAt >= VISIBLE_MS || nowMs < committedAt) {
            lastWord = null
            return false
        }
        val word = lastWord ?: return false
        recordUsage(word, emoji)
        return true
    }

    /** Test/visibility helper: how many times [word]→[emoji] was learned. */
    @Synchronized
    internal fun learnedCount(word: String, emoji: String): Int {
        val key = normalize(word) ?: return 0
        return learned[key]?.get(emoji.trim()) ?: 0
    }

    /**
     * Called from the single commit funnel with the text that actually reached the editor.
     * Suppression is decided here, once per commit, so a later render inside the cooldown window
     * cannot resurrect a suppressed offer.
     */
    @Synchronized
    fun noteCommitted(
        word: String?,
        enabled: Boolean = true,
        passwordField: Boolean = false,
        nowMs: Long = now(),
        owner: Long = 0L,
        movement: Long = 0L,
        allowsLearning: Boolean = true,
        connection: Any? = null,
    ) {
        pending = null
        shownRecorded = false
        lastWord = null
        this.owner = owner
        this.movement = movement
        this.connection = connection
        committedAt = nowMs
        if (!enabled || passwordField) return
        val key = normalize(word) ?: return
        // Remember the word even when it is only being re-committed inside the cooldown: if the
        // user then picks that same emoji by hand, the learning hook still has a word to tie it to.
        if (allowsLearning) lastWord = key
        val emoji = DICTIONARY[key] ?: if (allowsLearning) recommend(key) else null
        if (emoji == null) return
        if (key == lastShownWord && nowMs - lastShownAt < COOLDOWN_MS) return
        pending = Suggestion(key, emoji)
    }

    /** The offer valid for this render, or null when absent/expired. */
    @Synchronized
    fun pendingSuggestion(nowMs: Long = now()): Suggestion? {
        val offer = pending ?: return null
        if (nowMs - committedAt >= VISIBLE_MS || nowMs < committedAt) {
            pending = null
            shownRecorded = false
            return null
        }
        return offer
    }

    /** Mark the current offer as rendered once, so the 3 s cooldown starts at first display. */
    @Synchronized
    fun markShown(nowMs: Long = now()) {
        val offer = pending ?: return
        if (shownRecorded) return
        shownRecorded = true
        lastShownWord = offer.word
        lastShownAt = nowMs
    }

    /** The user tapped the chip: forget the offer (learning is recorded by the caller). */
    @Synchronized
    fun consumePending(): Suggestion? {
        val offer = pending
        pending = null
        shownRecorded = false
        return offer
    }

    /** Discard transient editor state; learned associations remain available in later sessions. */
    @Synchronized
    fun endSession() {
        clearPending()
        lastShownWord = ""
        lastShownAt = Long.MIN_VALUE
    }

    /** A new composition clears the old offer but keeps the same-editor cooldown. */
    @Synchronized
    fun clearPending() {
        pending = null
        lastWord = null
        shownRecorded = false
        connection = null
    }

    @Synchronized
    fun remainingMs(owner: Long, movement: Long, nowMs: Long = now(), connection: Any? = null): Long? {
        if (owner != this.owner || movement != this.movement || connection !== this.connection || pendingSuggestion(nowMs) == null) return null
        return VISIBLE_MS - (nowMs - committedAt)
    }

    /** True when the word itself may ever carry a recommendation (CJK, 2–8 chars). */
    fun isEligibleWord(word: String?): Boolean = normalize(word) != null

    /**
     * Render-side gate, kept pure so the boundary rules are unit-testable without a view:
     * an emoji chip already on the strip, the English layout, or a live preedit all suppress it.
     */
    fun shouldShow(hasEmojiChip: Boolean, englishMode: Boolean, preedit: String): Boolean =
        !hasEmojiChip && !englishMode && preedit.isEmpty()

    /** Clear learned counts and pending state (tests, and a future "reset learning" entry). */
    @Synchronized
    internal fun reset() {
        learned.clear()
        pending = null
        committedAt = 0L
        lastShownWord = ""
        lastShownAt = Long.MIN_VALUE
        shownRecorded = false
        lastWord = null
    }

    private fun normalize(word: String?): String? {
        val key = word?.trim().orEmpty()
        if (key.length < 2 || key.length > 8) return null
        return key.takeIf { candidate -> candidate.all { it in '\u4E00'..'\u9FFF' } }
    }

    private fun now(): Long = android.os.SystemClock.elapsedRealtime()
}
