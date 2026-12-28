/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.candidates

import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates
import java.lang.ref.WeakReference
import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Candidates published by the nine-key keyboard itself.
 *
 * The engine has no nine-key local-candidate channel any more, so the keyboard owns the list and
 * the candidate strip renders it before the engine page. A local chip carries the negative native
 * index `-1 - localIndex`, which the strip routes back here instead of to the engine.
 *
 * One composition has three pieces of keyboard-owned state: [texts], the digit run kept as a
 * [placeholder] when no word matched yet, and the syllable-separated [preedit] ("ni hao").
 */
internal object NineKeyLocalCandidates {

    data class ExactReadingExtra(val code: String, val reading: String, val words: List<String>)
    private val _exactReadingExtra = MutableStateFlow<ExactReadingExtra?>(null)
    val exactReadingExtra = _exactReadingExtra.asStateFlow()

    fun clearExactReadingExtra() { _exactReadingExtra.value = null }
    fun setExactReadingExtra(code: String, reading: String, words: List<String>) {
        _exactReadingExtra.value = ExactReadingExtra(code, reading, words.toList())
    }

    /** Native index the strip uses for the placeholder chip (the raw digit run). */
    const val PLACEHOLDER_INDEX = Int.MIN_VALUE

    /**
     * 忘记词汇后请键盘按新的隐藏表重算一轮本地候选。键盘 attach 时挂上、detach 时摘掉，
     * 这样候选栏（包括 48 dp 左列与展开窗）不需要引用键盘实例。
     */
    @Volatile
    var onForgotten: (() -> Unit)? = null

    fun notifyForgotten() {
        onForgotten?.invoke()
    }

    @Volatile
    private var items: List<String> = emptyList()

    @Volatile
    private var placeholder: String? = null

    @Volatile
    private var localPreedit: String? = null

    /** E: digit run the current local strip belongs to, used by the pinned-candidate store. */
    @Volatile
    private var code: String? = null

    /**
     * G77/G80: the winning split's complete-syllable directory (`zhe shi zhen kuai le`).
     *
     * The preview strip reads this through [preview]; only a directory the keyboard actually
     * accepted is published here, so a shorthand/mixed split can never be read back as syllables.
     */
    @Volatile
    private var segmentationPreview: String? = null

    /**
     * Letters behind the chip that is being committed. [clear] wipes [localPreedit] before the
     * service commits, so the service cannot read it back; the preedit guard still needs the
     * letters to swallow the engine echo that would otherwise stay in the editor.
     */
    @Volatile
    private var commitLetters: String? = null

    fun rememberCommitLetters(value: String?) {
        commitLetters = value
    }

    fun takeCommitLetters(): String? = commitLetters.also { commitLetters = null }

    fun setSegmentationPreview(value: String?) {
        segmentationPreview = value
    }

    fun segmentationPreview(): String? = segmentationPreview

    private var explicitReading: String? = null
    fun pinReading(): String? = code?.let { explicitReading ?: it }

    fun setCode(value: String?, reading: String? = null) {
        explicitReading = reading?.takeIf { it.isNotBlank() }
        code = value
        if (_exactReadingExtra.value?.code != value) clearExactReadingExtra()
    }

    fun code(): String? = code

    /** E: move persisted pinned words to the front without recomputing the whole strip. */
    fun reorderByPinned(pinned: List<String>) = reorderTo(pinned)

    /** Optimistic split switch: reorder the already-published page before the next publish. */
    fun reorderTo(order: List<String>) {
        if (order.isEmpty() || items.isEmpty()) return
        val existing = items.toHashSet()
        val head = order.filterTo(LinkedHashSet()) { it in existing }
        if (head.isEmpty()) return
        items = buildList {
            addAll(head)
            items.filterNotTo(this) { it in head }
        }
        notifyChange()
    }

    /**
     * Deeper prefix suggestions that are too weak for the strip page but belong in the expanded
     * grid, where the user explicitly asked for more choices.
     */
    @Volatile
    private var expandedExtra: List<String> = emptyList()

    /**
     * 分词候选：候选条上每一条属于哪一段、点它之后还剩哪些数字。由键盘发布、候选条只读。
     *
     * 与 [items] 分开保存，因为候选条需要知道「这一条来自第几段」才能把它画在「段1候选 /
     * 段2候选」下面；[commit] 也用它在点击时把数字消耗到正确的位置。
     */
    @Volatile
    private var segmentChips: List<NineKeySegmentedCandidates.Chip> = emptyList()

    /** 每段各自的候选（顺序与段一致），供展开窗画分段表头。 */
    @Volatile
    private var segmentSections: List<List<String>> = emptyList()

    /** 每段的读音（`jin tian`），与 [segmentSections] 同序；拿不到时是空串。 */
    @Volatile
    private var segmentReadings: List<String> = emptyList()

    private var commitHandler: ((String) -> Unit)? = null

    private var changeListener: WeakReference<() -> Unit>? = null

    private var preeditListener: WeakReference<() -> Unit>? = null

    /**
     * Detach tears the keyboard down while the candidate strip may already be leaving the window
     * hierarchy. Clearing the local run there must not notify listeners: a synchronous render can
     * otherwise post another expansion event into a window that is being removed.
     */
    @Volatile
    private var suspended = false

    @Volatile
    private var predictionPage = false

    /** 任务 3：无法识别时“原样上屏：<字母串>”候选的真实文本与显示文案。 */
    @Volatile
    private var literalText: String? = null

    @Volatile
    private var literalLabel: String? = null

    fun <T> withoutNotifications(block: () -> T): T {
        if (suspended) return block()
        suspended = true
        return try {
            block()
        } finally {
            suspended = false
        }
    }

    @Volatile var shortcuts: List<PinyinCustomPhrase> = emptyList()
        private set

    /** Publish both surfaces before notifying listeners, even when an older deep scan has finished. */
    fun updatePage(candidates: List<String>, phrases: List<PinyinCustomPhrase>, extra: List<String>,
                   onCommit: (String) -> Unit) {
        publish(candidates, false, onCommit, phrases, extra)
    }

    fun update(candidates: List<String>, phrases: List<PinyinCustomPhrase>, onCommit: (String) -> Unit) {
        publish(candidates, false, onCommit, phrases)
    }

    fun update(candidates: List<String>, onCommit: (String) -> Unit) {
        publish(candidates, false, onCommit)
    }

    /** Publish the follow-up prediction page; [isPredictionPage] becomes true (G224). */
    fun updateWithPrediction(candidates: List<String>, onCommit: (String) -> Unit) {
        publish(candidates, true, onCommit)
    }

    private fun publish(
        candidates: List<String>, prediction: Boolean, onCommit: (String) -> Unit,
        phrases: List<PinyinCustomPhrase> = emptyList(),
        extra: List<String>? = null,
    ) {
        shortcuts = phrases
        items = candidates
        if (extra != null) setExpandedExtra(extra)
        else if (prediction) expandedExtra = emptyList()
        predictionPage = prediction
        if (prediction) {
            literalText = null
            literalLabel = null
            // 预测页没有「第 N 段」的概念：上一轮的分段候选必须一起丢掉，否则旧标签还能被
            // 解析成一次分段上屏。
            segmentChips = emptyList()
            segmentSections = emptyList()
            segmentReadings = emptyList()
        }
        commitHandler = onCommit
        notifyChange()
    }

    fun isPredictionPage(): Boolean = predictionPage

    /** 任务 3：记录/清除“原样上屏”兜底候选；[label] 是候选条上显示的文案。 */
    fun setLiteralFallback(text: String?, label: String?) {
        literalText = text
        literalLabel = label
    }

    fun literalFallbackText(): String? = literalText

    fun literalFallbackLabel(): String? = literalLabel

    fun clear() {
        clearExactReadingExtra()
        items = emptyList()
        shortcuts = emptyList()
        expandedExtra = emptyList()
        segmentChips = emptyList()
        segmentSections = emptyList()
        segmentReadings = emptyList()
        placeholder = null
        localPreedit = null
        code = null
        segmentationPreview = null
        predictionPage = false
        literalText = null
        literalLabel = null
        commitHandler = null
        notifyChange()
        notifyPreeditChange()
    }

    fun texts(): List<String> = items

    /** Words the expanded window may append after [texts], strongest first. */
    fun setExpandedExtra(words: List<String>) {
        expandedExtra = if (words == items) emptyList() else words
    }

    /**
     * 发布这一轮的分词结果：每条 chip 属于哪段、点它消耗/留下哪些数字。
     * 传空表即表示本轮没有分段候选（候选条按普通列表渲染）。
     */
    fun setSegmentPlan(
        chips: List<NineKeySegmentedCandidates.Chip>,
        sections: List<List<String>>,
        readings: List<String> = emptyList(),
    ) {
        segmentChips = chips
        segmentSections = sections
        segmentReadings = readings
    }

    fun segmentChips(): List<NineKeySegmentedCandidates.Chip> = segmentChips

    /** 每段各自的候选，供「段1候选 / 段2候选 …」形式的分段 UI 使用。 */
    fun segmentSections(): List<List<String>> = segmentSections

    /** 分段表头用的读音（`jin tian`），与 [segmentSections] 同序。 */
    fun segmentReadings(): List<String> = segmentReadings

    /**
     * 把被点的标签解析回它所属的分段候选；标签过期、串已变长或根本不属于任何一段时返回 null，
     * 调用方回退到普通候选上屏路径。
     */
    fun segmentChipAt(label: String, buffer: String): NineKeySegmentedCandidates.Chip? =
        NineKeySegmentedCandidates.resolve(segmentChips, label, buffer)

    /** Full list the expanded window renders: strip page plus the deep prefix suggestions. */
    fun expandedTexts(): List<String> {
        if (expandedExtra.isEmpty()) return items
        val out = ArrayList<String>(items.size + expandedExtra.size)
        val seen = HashSet<String>(items.size * 2)
        items.forEach { if (seen.add(it)) out += it }
        expandedExtra.forEach { if (seen.add(it)) out += it }
        return out
    }

    fun placeholder(): String? = placeholder

    fun setPlaceholder(text: String?) {
        if (placeholder == text) return
        placeholder = text
        notifyChange()
    }

    fun preedit(): String? = localPreedit

    /**
     * G77/G80: the one string the preview strip may paint while nine-key owns the composition.
     *
     * [segmentationPreview] (the winning split's full-syllable directory) wins; otherwise the
     * compact [localPreedit] hint is used. Both are published by the keyboard from the same split
     * the candidates were built from, so the strip and the chips always agree. `null` means
     * nine-key does not own the composition and the engine preedit path applies.
     */
    fun preview(): String? = segmentationPreview ?: localPreedit

    fun setPreedit(text: String?) {
        if (localPreedit == text) return
        localPreedit = text
        // Clearing the composition must clear the directory too: otherwise [preview] would keep
        // returning the stale syllables after上屏/清空 (callers only call setPreedit(null)).
        if (text == null) segmentationPreview = null
        notifyPreeditChange()
    }

    fun setChangeListener(listener: (() -> Unit)?) {
        changeListener = listener?.let { WeakReference(it) }
    }

    fun setPreeditListener(listener: (() -> Unit)?) {
        preeditListener = listener?.let { WeakReference(it) }
    }

    /** Drop one chip (the strip's "forget" action); returns true when it was present. */
    fun remove(text: String): Boolean {
        if (text !in items) return false
        items = items.filterNot { it == text }
        notifyChange()
        return true
    }

    /**
     * Route a tap on a local chip back to the keyboard. Accepts every chip the expanded window
     * renders (the strip page plus [expandedExtra]) and the placeholder run; returns false when
     * the chip is unknown or no commit handler is currently installed.
     */
    fun commit(text: String): Boolean {
        if (text.isEmpty()) return false
        val commit = commitHandler ?: return false
        // The strip may still hold a chip label from before a reorder (pinned words, optimistic
        // split switch). Accept every text the current list knows, and let an unknown but
        // non-empty label fall through to the keyboard: the keyboard commits it literally
        // instead of dropping the tap.
        commit(text)
        return true
    }

    /** Expanded window: true when this composition has anything local to mirror. */
    fun hasLocalChips(): Boolean =
        items.isNotEmpty() || placeholder != null || literalLabel != null

    /** Index-based variant used by the expanded window (index into [expandedTexts]). */
    fun commitAt(index: Int): Boolean {
        val text = expandedTexts().getOrNull(index) ?: return false
        return commit(text)
    }

    private fun notifyChange() {
        if (suspended) return
        changeListener?.get()?.invoke()
    }

    private fun notifyPreeditChange() {
        if (suspended) return
        preeditListener?.get()?.invoke()
    }
}
