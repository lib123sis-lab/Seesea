/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy

import org.fcitx.fcitx5.android.input.candidates.NineKeyScript
import org.fcitx.fcitx5.android.data.keycustom.KeyLayout
import android.os.Trace
import android.util.TypedValue
import org.fcitx.fcitx5.android.core.runtime.FixtureTimingTrace
import org.fcitx.fcitx5.android.input.candidates.NineKeyLiteralLetters
import org.fcitx.fcitx5.android.data.correction.NeighborCorrection
import org.fcitx.fcitx5.android.input.candidates.AdaptiveCorrection
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.View
import org.fcitx.fcitx5.android.input.preedit.NineKeySyllableEditor
import androidx.appcompat.app.AlertDialog
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.allViews
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.DebugBus
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.core.KeyStates
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.iceKeyboardPalette
import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.fcitx.fcitx5.android.data.lm.WordBigramProvider
import org.fcitx.fcitx5.android.data.ranking.ContextScorer
import org.fcitx.fcitx5.android.data.ranking.ContextScorerLoader
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.data.prefs.CandidateChipDensity
import org.fcitx.fcitx5.android.input.candidates.expanded.window.BaseExpandedCandidateWindow
import org.fcitx.fcitx5.android.input.candidates.NineKeyLearnedWords
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyAll
import org.fcitx.fcitx5.android.data.lexicon.ninekey.G63DictProbe
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateBudget
import org.fcitx.fcitx5.android.input.candidates.NineKeyFormatCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyFull
import org.fcitx.fcitx5.android.input.candidates.NineKeyWholeWord
import org.fcitx.fcitx5.android.input.candidates.NineKeyInitialsFilter
import org.fcitx.fcitx5.android.input.candidates.NineKeyExactReading
import org.fcitx.fcitx5.android.input.candidates.NineKeyPrefixChoices
import org.fcitx.fcitx5.android.input.candidates.NineKeyChoicePolicy
import org.fcitx.fcitx5.android.input.candidates.NineKeyReading
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidateRules
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.candidates.NineKeyAsyncPlanGuard
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePool
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePoolStamp
import org.fcitx.fcitx5.android.input.candidates.NineKeyCandidatePoolStore
import org.fcitx.fcitx5.android.input.candidates.NineKeyCharacters
import org.fcitx.fcitx5.android.input.candidates.NineKeyEmoji
import org.fcitx.fcitx5.android.input.candidates.NineKeyFuzzy
import org.fcitx.fcitx5.android.input.candidates.NineKeyLearnedBoost
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyPerf
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs
import org.fcitx.fcitx5.android.input.candidates.NineKeyPreviewText
import org.fcitx.fcitx5.android.input.candidates.NineKeyRanking
import org.fcitx.fcitx5.android.input.candidates.NineKeyResultLimits
import org.fcitx.fcitx5.android.input.candidates.NineKeyScoring
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmentationPrefs
import org.fcitx.fcitx5.android.input.candidates.NineKeySegmenter
import org.fcitx.fcitx5.android.input.candidates.PinnedCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyShorthand
import org.fcitx.fcitx5.android.input.candidates.NineKeySingleDigit
import org.fcitx.fcitx5.android.input.candidates.NineKeySlotMemo
import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.fcitx.fcitx5.android.input.candidates.NineKeyUsage
import org.fcitx.fcitx5.android.input.ninekey.LatestOnlyExecutor
import org.fcitx.fcitx5.android.input.ninekey.NineKeyDpPrewarmer
import org.fcitx.fcitx5.android.input.ninekey.NineKeyDpWiring
import org.fcitx.fcitx5.android.input.ninekey.NineKeyInitialsHint
import org.fcitx.fcitx5.android.input.ninekey.NineKeyReadingCache
import org.fcitx.fcitx5.android.input.ninekey.NineKeyReadingShape
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedPlanCache
import org.fcitx.fcitx5.android.input.ninekey.NineKeySessionRetention
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.preedit.NineKeySyllableReselect
import org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle
import splitties.views.dsl.constraintlayout.bottomToBottomOf
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.topToTopOf
import splitties.views.dsl.core.add
import splitties.views.imageResource
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.utils.MainThreadBudget
import timber.log.Timber

@SuppressLint("ViewConstructor")
class NineKeySentenceKeyboard(context: Context, theme: Theme) :
    BaseKeyboard(context, theme, Layout, KeyLayout.NINE.modeId), BaseExpandedCandidateWindow.LocalCandidateController {
    companion object {
        const val Name = "NineKeySentence"

        /** 任务 3：无法识别时的原样上屏候选前缀。 */
        private const val LITERAL_CANDIDATE_PREFIX = "原样上屏："

        /**
         * 逐音节回选：最多记多少段已上屏的文字。一段两三个字，32 段足够覆盖一次长句会话，
         * 再多也没有回选价值（菜单本身也放不下）。
         */
        private const val RESELECT_MAX_SECTIONS = 32

        /**
         * 279：分段 DP 与八表取词各自保留几个最近串。8 足够覆盖「退格一位 → 再打回来」和
         * 左列上下回选相邻切分；再多只是白白占内存。
         */
        private const val SEGMENT_MEMO_CAPACITY = 8
        private const val CANDIDATE_MEMO_CAPACITY = 8

        /**
         * P：超过这个位数只喂侧栏首行。每多一行都要查一次候选数并读一次锁定偏好，而长串连打
         * 时这一列用户根本来不及看；展开窗仍然能拿到完整分行。
         */
        private const val SIDE_COLUMN_ROW_DIGITS = 8

        /** 用户反馈 ②：整串同一个键（www/xxx/ttt）至少三位才按「重复音节」解释。 */
        private const val MIN_REPEATED_RUN_DIGITS = 3

        /**
         * E3：一次提交最多记几个「跳过」。
         *
         * 只记紧邻所选词之前的几个：再靠后的候选用户多半没扫到，记下来只会把噪声当负样本。
         */
        private const val MAX_SKIPS_PER_COMMIT = 3

        /**
         * 整句 DP 的预热串。第 0 次 DP 要付 LM provider 首加载 + JIT 的代价（真机实测 20ms，
         * 而暖态 p95 只有 14.5ms）。词表就绪后在后台空跑一次，用户第一次按键就不用再付这笔钱。
         */
        private const val DP_PREWARM_DIGITS = "54684268"

        private const val SIDE_COLUMN_FRACTION = 0.12f
        // All four rows share the left inset. The third column ends where Return starts.
        private const val GRID_COL_PERCENT = (1f - RETURN_COLUMN_WIDTH) / 3f

        private fun digit(value: Char, letters: String) = KeyDef(
            KeyDef.Appearance.AltText(
                displayText = letters.lowercase(),
                altText = value.toString(),
                textSize = 20f,
                percentWidth = GRID_COL_PERCENT,
            ),
            setOf(
                KeyDef.Behavior.Press(KeyAction.NineKeyAction(value)),
                // PLAN3 #25: an up-swipe bypasses pinyin and commits the literal digit, so a
                // phone number can be typed without switching to the number layout.
                KeyDef.Behavior.Swipe(KeyAction.CommitAction(value.toString()))
            ),
            popup = arrayOf(KeyDef.Popup.Keyboard(letters.lowercase(),
                (value + letters.lowercase()).map { it.toString() }.toTypedArray()))
        )

        /**
         * 词键：Gboard 第 1 行最左的「词」。语义按「打开候选展开」实现（和候选条右端箭头、
         * 右侧动作列的展开键同一个入口 [KeyAction.ToggleExpandAction]），不提交、不清空 preedit。
         */
        private fun wordKey() = KeyDef(
            KeyDef.Appearance.AltText(
                displayText = "词",
                altText = "0 1",
                textSize = 16f,
                textStyle = android.graphics.Typeface.BOLD,
                percentWidth = GRID_COL_PERCENT,
                variant = KeyDef.Appearance.Variant.Alternative
            ),
            setOf(KeyDef.Behavior.Press(KeyAction.ToggleExpandAction)),
            popup = arrayOf(KeyDef.Popup.Keyboard("词", arrayOf("0", "1")))
        )

        val Layout = listOf(
            listOf(
                wordKey(),
                digit('2', "ABC"),
                digit('3', "DEF"),
                NineKeyBackspaceKey(RETURN_COLUMN_WIDTH)
            ),
            listOf(digit('4', "GHI"), digit('5', "JKL"), digit('6', "MNO"), NineKeyContextKey()),
            listOf(digit('7', "PQRS"), digit('8', "TUV"), digit('9', "WXYZ"), LayoutSwitchKey("?123", NumberKeyboard.Name, RETURN_COLUMN_WIDTH)),
            standardBottomRow(nineKey = true)
        )
    }

    // The shipped tables live in [NineKeyLexicon] and are parsed once per process on a
    // background thread started by [onAttach] (E1), by the deferred charging/idle job (PWR-3), or
    // on demand when the first digit arrives (PWR-6 keeps the two optional costs off the path
    // while the device saves power), so no keystroke ever parses them.

    /** PLAN3 #21: the digit run, testable without a View (see [NineKeySessionBuffer]). */
    private val session = NineKeySessionBuffer()

    /** PLAN3 #24: the last run a backspace or swipe-clear dropped, restorable once. */
    private val undo = NineKeyUndo()

    /**
     * G216: one request/gate/undo stack for engine choices, local chips, predictions and undo.
     * The keyboard performs the editor side effect; this only decides what/when/how.
     */
    private val commits = NineKeyCommitPipeline()

    /**
     * 逐音节回选的历史：这一轮会话里已经上屏的「段」，每段带着自己的数字码与文字。
     *
     * 上屏的文字已经离开 preedit，键盘只能靠这张表知道「第 N 段之后还剩哪些字要删」；
     * 段表在 [commitLocalCandidate]/[commitSegment] 里追加，在清空会话/删已上屏文字时丢弃。
     */
    private val committedSections = ArrayList<NineKeySyllableReselect.Section>(8)

    /**
     * Width of the extra left column; all four rows are shifted right by it (Gboard 参考布局).
     *
     * Gboard 参考布局：**按键盘宽度的 [SIDE_COLUMN_FRACTION]（12%）取**，不再按字体缩放取
     * 48/52/56dp（1080 宽屏上那是 13–16%，比参考图宽）。用户拖过栏边（
     * [sideColumnWidthOverridePx]）后沿用拖动值；宽度未知时退回 dp 估计。
     */
    private var sideColumnWidthOverridePx = 0
    private val sideColumnWidth: Int
        get() {
            if (sideColumnWidthOverridePx > 0) return sideColumnWidthOverridePx
            val keyboardWidth = width
            if (keyboardWidth > 0) {
                return (keyboardWidth * SIDE_COLUMN_FRACTION + 0.5f).toInt()
            }
            return (sideColumn.requestedWidthDp * resources.displayMetrics.density + 0.5f).toInt()
        }

    /** 把左栏宽度与 4 行的左缩进一起推到 [px]（构造期与 [onSizeChanged] 共用）。 */
    private fun applySideColumnWidth(px: Int) {
        if (px <= 0) return
        // Gboard 参考布局：左符号栏跨满 4 行，底行也从窄栏右侧开始。
        keyRows.forEach { row ->
            val lp = row.layoutParams as? ConstraintLayout.LayoutParams ?: return@forEach
            if (lp.marginStart != px) {
                row.updateLayoutParams<ConstraintLayout.LayoutParams> { marginStart = px }
            }
        }
        val lp = sideColumn.layoutParams as? ConstraintLayout.LayoutParams ?: return
        if (lp.width != px) {
            sideColumn.updateLayoutParams<ConstraintLayout.LayoutParams> { width = px }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0) return
        // 拖出来的宽度只在还能装进键盘时保留，换视口后回到 12%。
        if (sideColumnWidthOverridePx >= w / 2) sideColumnWidthOverridePx = 0
        applySideColumnWidth(sideColumnWidth)
    }

    /** Two-state left column: punctuation by usage, or the current digit run's segmentations. */
    internal val sideColumn = NineKeySideColumn(
        context,
        theme,
        onPunctuation = { text ->
            // 标点也是已上屏文字的一部分：记成「没有数字码的段」，这样回选到它前面的音节时
            // 它会被一起退回 preedit（否则光标前的文字就和段表对不上，回选只能放弃）。
            rememberCommittedSection("", text)
            onAction(KeyAction.CommitAction(text))
        },
        onOpenSymbols = {
            onAction(KeyAction.LayoutSwitchAction(PickerWindow.Key.Symbol.name))
        },
        onSegmentationSelected = { selectSegmentation(it) },
        onLetterSelected = { letter ->
            val digit = session.digits.singleOrNull()
            if (digit != null && letter in NineKeySingleDigit.lettersFor(digit)) {
                selectedLetter = NineKeySideColumnLogic.nextLetterFilter(selectedLetter, letter)
                pickedInitials = selectedLetter?.toString()
                pickedReading = null
                publishLocalCandidates()
            }
        },
        onExpand = { onToggleExpand?.invoke() },
        onCollapse = { onToggleExpand?.invoke() },
    )

    private val plans = NineKeySentencePlans(
        this, { digitBuffer }, ::segmentReading, ::fixtureTimingActive, { publishLocalCandidates() }
    )

    private val expandedRecall = NineKeyExpandedRecall(this, { digitBuffer }) {
        invalidateCandidateMemo()
        candidatePool.invalidate()
        lastPublishSignature = null
        publishLocalCandidates()
    }

    private val recall = NineKeyLocalRecall(
        context, ::fullPinyinOf, ::initialsOfWord, ::activeContextScorer, expandedRecall::warmPrefix
    )

    init {
        NineKeyAll.setShardedEnabled(NineKeyPrefs.shardedAll(context))
        sideColumn.onSegmentationSwipe = { delta -> swipeSegmentation(delta) }
        sideColumn.onSegmentationLocked = { row -> lockSegmentation(row) }
        sideColumn.onCommitAll = { commitWholeRun() }
        sideColumn.onInitialsSelected = { initials ->
            // m02501 C: a tap must change the *filter*, not only the highlight. The column can
            // hand back a stale value from the previous run; NineKeyInitialsFilter rejects it.
            val filter = NineKeyInitialsFilter.apply(digitBuffer, initials)
            if (filter.isNotEmpty()) {
                // Tap the highlighted hint again to restore the complete digit bucket.
                val release = pickedInitials == filter && session.initialChoices.any { it.initials == filter }
                session.initialChoices = if (release) emptyList() else sideColumn.visibleInitials
                pickedInitials = if (release) null else filter
                pickedReading = null
                publishLocalCandidates()
            }
        }
        sideColumn.onSegmentationInitials = { initials ->
            pickedInitials = NineKeyInitialsFilter.apply(digitBuffer, initials).takeIf { it.isNotEmpty() }
            pickedReading = null
        }
        sideColumn.onSegmentationCount = { row -> countCandidatesForInitials(row.initials) }
        // 逐音节回选：长按左列（候选条被上屏文字占住时的唯一入口）弹「回到第 N 音节」列表。
        // 列表本身走候选条，点哪一格就回选到那一格，不额外开弹窗。
        sideColumn.setOnLongClickListener { openSyllableReselectMenu() }
    }

    /** Set by [KeyboardWindow] to the shared 26-key candidate expansion implementation. */
    var onToggleExpand: (() -> Unit)? = null
        set(value) {
            field = value?.let { toggle ->
                {
                    // The toggle detaches this keyboard (expanded window) and attaches it again
                    // on collapse; the digit run has to survive that round trip (#3).
                    windowSwitchKeepsSession = true
                    toggle()
                }
            }
        }

    private var windowSwitchKeepsSession = false

    /** #2: a segmentation the user explicitly tapped in the left column; null = automatic DP. */
    private var pickedSegmentation: NineKeySegmenter.Segmentation? = null

    /** Lazily loaded char -> base syllable map (handwriting/pinyin.tsv), used to honor a tap. */
    @Volatile
    private var charReadingTable: Map<Char, String>? = null

    private val sentenceDpPrewarmer = NineKeyDpPrewarmer(this, ::fixtureTimingActive, ::prewarmSentenceDp)

    private var segmentations: List<NineKeySegmenter.Segmentation> = emptyList()
    private var selectedSegmentation = 0

    /** D3: initials hint or split initials the user tapped; null = no extra filter. */
    private var pickedInitials: String? = null

    /**
     * m02501 C: full pinyin of the split the user tapped (`ganba` for `gan|ba`). Filtering by the
     * split reading is what tells `gan ba` from `gao ba`; a whole-word initials filter cannot.
     */
    private var pickedReading: String? = null

    /** #1: local chips rendered by the last publish, mapped to the text a format chip commits. */
    private val formatCommit = HashMap<String, String>()

    /**
     * #3: true while this keyboard owns a live composition. The expanded candidate window reads
     * this (together with [NineKeyLocalCandidates.hasLocalChips]) because it outlives the view
     * detach that clears the strip's own snapshot.
     */
    @Volatile
    var isActive: Boolean = false

    /** L2: canonical digit code -> bucket size (capped at 10, enough for 少/中/多). */
    private val segmentationCountCache = HashMap<String, Int>()

    /**
     * The rows actually rendered in the narrow left column. [NineKeySegmenter.distinctForDisplay]
     * may drop later rows that would render as the same clipped label, so a tap index maps back
     * through this list instead of indexing [segmentations] directly.
     */
    private var displayedSegmentations: List<NineKeySegmenter.Segmentation> = emptyList()

    /**
     * #2: the run only split with [NineKeySegmenter.segmentMixed] (letters mixed with initials,
     * e.g. `kekge`). Mixed initials cannot re-encode to the typed digits, so candidate lookup for
     * such a run must use the shorthand fallback instead of the per-segmentation index codes.
     */
    private var mixedFallback = false

    /** T2: after one digit the column shows letters; a tap narrows the candidates to that letter. */
    private var selectedLetter: Char? = null

    /** The last locally committed word, used as bigram context for the next candidate ranking. */
    private var lastCommittedWord: String? = null

    /**
     * 卡顿整改：词 → 读音的 LRU。同一个候选在一次 [publishLocalCandidates] 里会被问 3–4 次
     * （[readingAwareCandidates]、[longestCandidateCode]、[readingOf]、[initialsOfWord]）。
     */
    private val readingCache = NineKeyReadingCache()

    /**
     * P：分段 DP 的小 LRU。13 位串要试几百条音节边，而一次按键里 [publishLocalCandidates]
     * 会被重发多次（预测/整句 DP/分词计划就绪），缓存键相同就直接复用上一次的切分。
     *
     * 279：从单槽升到 [SEGMENT_MEMO_CAPACITY] 槽 —— 退格一位再打回来、或在左列回选相邻
     * 切分时，上一串的 DP 仍然可用，不必每次都把几百条音节边重跑一遍。
     */
    private val prefixSession = NineKeySegmenter.PrefixSession()
    private val segmentationMemo = NineKeySlotMemo<SegmentRun>(capacity = SEGMENT_MEMO_CAPACITY)

    /**
     * P：八表取词结果的小 LRU。取词是整个发布里最贵的一段（8+ 次表查询 + 逐候选读音编码），
     * 同一串的二次发布不该重算；上屏、忘记词汇、词库换代都会让它整体失效。
     *
     * 279：同样从单槽升到 [CANDIDATE_MEMO_CAPACITY] 槽，覆盖「退格再打回」与左列回选。
     * 空结果依旧不缓存 —— 那往往只是词库还没就绪。
     */
    private val candidateMemo =
        NineKeySlotMemo<List<String>>(capacity = CANDIDATE_MEMO_CAPACITY)

    /** 一次分段的产物：切分列表 + 是否走了 mixed 兜底。 */
    private class SegmentRun(
        val segmentations: List<NineKeySegmenter.Segmentation>,
        val mixed: Boolean,
    )

    /** 卡顿整改：展开窗深前缀预取的延迟任务；连打时不断重置，手停下来才真的扫两遍表。 */

    private var exactReadingEpoch = 0L
    // r11 ②：本地预览模式下引擎 preedit 为空，音节替换改为「本地重建」，用这串覆盖
    // 发布出去的 preedit（长度和当前 digit 串对不上时自动作废，见 publishLocalCandidates）。
    private var localSyllableOverride: List<String>? = null
    private var sideReading: NineKeySideReading? = null

    private val exactReadingMain = android.os.Handler(android.os.Looper.getMainLooper())
    private var learningAttachEpoch = 0L
    private var learningSessionEpoch = 0L

    /** Graded backspace: the first repeat after 400 ms deletes a word, after 1.2 s a sentence. */
    private var backspaceRunStartMs = 0L
    private var lastBackspaceAtMs = 0L

    /** I: the digit run whose input-to-candidates timer is already running (perf only). */
    private var perfInputBuffer: String? = null

    /**
     * 二.1: 上下文打分器（bigram 资源，5.6 MB）。它只参与候选条最后
     * 一步的重排，不参与 S3 预测，所以即使「下一词预测」在设置里被关掉也照样能加载。加载走
     * [warmContextScorer] 的后台线程；未就绪时 [activeContextScorer] 返回 null，候选条原序。
     */
    @Volatile
    private var contextScorer: ContextScorer? = null
    private var contextScorerLoadAttempted = false

    /**
     * 设置项 `candidate_enhancements/context_scoring` 的快照（在 [onAttach] 读一次）。关闭时
     * 候选主路径只多一次 null 判断，不读 pref、不碰 bigram 资源，零开销。
     */
    private var contextScoringOn = false

    /**
     * P0: the first digits can arrive before [NineKeyLexicon] has finished parsing its tables; the
     * strip then stays empty (the old behaviour showed only the engine candidates, e.g. 57 lost
     * 沮丧/两球). Republish the current run once the tables are ready.
     */
    private val lexiconReadyListener: () -> Unit = {
        // 词表换了，旧的桶计数全部作废：左列的分段徽标（·n / 9+）不能拿上一份词表数出来的数字。
        segmentationCountCache.clear()
        prewarmSentenceDp()
        if (isAttachedToWindow && !session.isEmpty) {
            Timber.d("ninekey lexicon ready, republish digits=%d", digitBuffer.length)
            publishLocalCandidates()
        }
    }

    /**
     * M-24：宿主最近一次下发的编辑器动作图标（搜索/下一项/完成/发送/回车）。
     *
     * 输入态右下角固定显示蓝色 ←；空闲态必须恢复宿主动作图标，不能写死搜索图标。九键在
     * 每次 preedit 变化时都会调 [refreshRightColumnKey]，如果这里继续硬编码 🔍，
     * NEXT/DONE/SEND 字段的键面就会被覆盖回放大镜（本轮 emulator-5554 实测）。
     * 声明在 [init] 之前：构造期的 [refreshRightColumnKey] 会读它，晚于 init 初始化会短暂
     * 拿到 0（Kotlin 属性/init 按文本顺序执行）。
     */
    private var returnActionDrawable: Int = R.drawable.ic_baseline_search_24

    init {
        keyRows.forEach { row ->
            if (row.id == View.NO_ID) row.id = View.generateViewId()
            row.updateLayoutParams<ConstraintLayout.LayoutParams> {
                marginStart = sideColumnWidth
            }
        }
        add(
            sideColumn,
            lParams(width = sideColumnWidth, height = 0) {
                topToTopOf(keyRows[0])
                bottomToBottomOf(keyRows[3])
                leftOfParent()
            }
        )
        sideColumn.showIdle()
        // Gboard 参考布局：9 个字母键的角标钉右上角（小写字母串 + 上标数字），不受主题
        // punctuationPosition 影响；其余键盘照旧跟随主题。
        keyRows.forEach { row ->
            row.allViews.filterIsInstance<AltTextKeyView>().forEach bindKey@{ key ->
                key.pinTopRightAltText()
                val face = key.def as KeyDef.Appearance.AltText
                if (face.altText.length != 1) return@bindKey
                if (theme.iceKeyboardPalette() != null) key.mainText.text = face.displayText.uppercase()
            }
        }
        // 右侧动作列第 2 行两态：空闲=表情、输入态=清除（见 [refreshRightColumnKey]）。
        refreshRightColumnKey(composing = false)
        refreshKeyLabels()
        // L5: live width drag from 48 to 56dp; keep the 3x3 grid's left margin and the column
        // itself in step without rebuilding the keyboard. 拖动值优先于 12% 的默认比例。
        sideColumn.onWidthChanged = { widthDpValue ->
            val px = (widthDpValue * resources.displayMetrics.density + 0.5f).toInt()
            sideColumnWidthOverridePx = px
            applySideColumnWidth(px)
        }
        // #49: the 「简拼」 hint in the left column re-runs the local lookup, whose shorthand
        // fallback (abbrev -> index -> prefix -> phrases) resolves runs without syllables.
        sideColumn.onAbbrevHintClick = { if (digitBuffer.isNotEmpty()) publishLocalCandidates() }
        // P0: start the table load right away instead of waiting for onAttach + a grace period,
        // and listen for completion so a digit typed during the load window still gets its
        // local candidates as soon as the tables are ready.
        // 清单 8：prefs 可能在设置页被改过；attach 时重新取一次（已加载的词典不回退，
        // 下一次进程重启才生效，见交付说明）。
        NineKeyAll.setShardedEnabled(NineKeyPrefs.shardedAll(context))
        NineKeyLexicon.addReadyListener(lexiconReadyListener)
        NineKeyLexicon.prewarm(context)
        Thread {
            charReadingTable = loadCharReadings()
            // 卡顿整改：简拼表也只在后台预热一次，按键路径只读已加载的表。
            runCatching { PinyinAbbrevIndex.load(context) }
        }.apply {
            name = "nine-key-char-readings"
            isDaemon = true
            start()
        }
    }

    /** Nine-key digits typed since the composition was last cleared (never longer than 96). */
    private val digitBuffer: String get() = session.digits

    internal val pendingEditText: String?
        get() = if (session.isEmpty) null else outputPreeditText()

    internal fun resetAfterEditorCommand() {
        committedSections.clear()
        lastCommittedWord = null
        clearLocalState("editor-command")
    }

    override fun onAction(action: KeyAction, source: KeyActionListener.Source) {
        // A binding may also come from the toolbar. Let the same handler decide whether
        // to keep the reading (undo, empty clipboard), finish it or discard it.
        if (action is KeyAction.ToolAction && action.id.startsWith("edit:")) {
            super.onAction(action, source)
            return
        }
        // A commit can arrive before Choreographer has shown the last digit.
        if (digitPublishScheduled && (action is KeyAction.ToggleExpandAction ||
                action is KeyAction.CommitAction || (action is KeyAction.SymAction &&
                    (action.sym.sym == FcitxKeyMapping.FcitxKey_space ||
                        action.sym.sym == FcitxKeyMapping.FcitxKey_Return)))) {
            publishLocalCandidates()
        }
        if (action is KeyAction.FcitxKeyAction && (action.act == "," || action.act == ".")) {
            val mark = if (action.act == ",") "，" else "。"
            onAction(KeyAction.CommitAction(mark), source)
            return
        }
        if (action is KeyAction.ClearPreeditAction) {
            if (digitBuffer.isNotEmpty() || imeService()?.appliedHostComposition().isNullOrEmpty() == false) {
                clearPreeditOnly()
            } else {
                super.onAction(KeyAction.PickerSwitchAction(PickerWindow.Key.Emoji), source)
            }
            return
        }
        if (action is KeyAction.ToggleExpandAction) {
            // 和候选条右端箭头同一入口，不提交 preedit、不清空 digit run、不动光标。
            onToggleExpand?.invoke()
            return
        }
        if (action is KeyAction.NineKeyAction) sentenceDpPrewarmer.cancelPending()
        // M-23：长按空格/语言键只是打开「更改键盘」面板，不是组合边界。面板的取消、点外、
        // 返回和选当前项都必须保持本地数字串、候选和引擎组合原样，不能在这里清掉。
        if (action is KeyAction.SpaceLongPressAction || action is KeyAction.LangSwitchLongAction) {
            super.onAction(action, source)
            return
        }
        // PLAN3 #13: a digit in direct mode becomes literal text, never an engine composition.
        if (action is KeyAction.NineKeyAction && NineKeyPrefs.directDigits(context)) {
            session.clear()
            super.onAction(KeyAction.LocalCandidateAction(action.key.toString()), source)
            return
        }
        // 未点候选直接按输出/回车：把当前拼音原样上屏。九键的数字串本身不是文字，这里优先取
        // 宿主 composing（用户看到的字母），没有时退回当前切分的 preedit / 简拼串，再退数字。
        if (action is KeyAction.SymAction &&
            action.sym.sym == FcitxKeyMapping.FcitxKey_Return &&
            !session.isEmpty
        ) {
            // 用户反馈（r12 ②）：输出键必须 commit 当前 preedit 原文，再触发编辑器动作。
            // - 引擎已有 composing（host）：直接放行 Return，由引擎 commit 一次 preedit 再
            //   触发 performEditorAction，避免我们和引擎各 commit 一次。
            // - 本地预览模式（引擎 composing 为空）：本地 CommitAction 上屏原文后再放行
            //   Return 触发编辑器动作。
            val host = imeService()?.appliedHostComposition()?.trim().orEmpty()
            val raw = outputPreeditText()
            clearLocalState("raw-return")
            Timber.d("ninekey output commit preedit=%s", raw)
            if (host.isEmpty() && raw.isNotEmpty()) {
                super.onAction(KeyAction.CommitAction(raw), source)
            }
            super.onAction(action, source)
            return
        }
        // hhh: with no full-syllable segmentation the engine would commit "h h h". Commit the
        // compact initials (and drop the run) instead, matching what the candidates strip shows.
        if (action is KeyAction.SymAction &&
            action.sym.sym == FcitxKeyMapping.FcitxKey_space &&
            !session.isEmpty && segmentations.isEmpty()
        ) {
            val compact = fallbackInitials(digitBuffer).replace(" ", "")
            if (compact.isNotEmpty()) {
                clearLocalState("compact-commit")
                super.onAction(KeyAction.LocalCandidateAction(compact), source)
                return
            }
        }
        val now = SystemClock.uptimeMillis()
        when {
            action is KeyAction.NineKeyAction -> {
                selectedLetter = null
                val previous = if (session.isEmpty) null else sideReading ?: localSyllableOverride?.let { parts ->
                    if (parts.isEmpty() || pickedReading != parts.joinToString("")) null
                    else NineKeySideReading(session.digits, parts, parts.lastIndex, parts.last())
                }
                session.append(action.key)
                selectedSegmentation = 0
                pickedSegmentation = null
                pickedInitials = null
                sideReading = previous?.resized(session.digits)
                pickedReading = sideReading?.syllables?.joinToString("")
                localSyllableOverride = null
            }
            action is KeyAction.SymAction &&
                action.sym.sym == FcitxKeyMapping.FcitxKey_BackSpace -> {
                // 用户反馈 ⑤：有音节高亮时 ⌫ = 退出编辑态，不删音节、不动 preedit。
                if (NineKeySyllableEditor.activeIndex >= 0) {
                    Timber.d(
                        "ninekey syllable edit cleared by backspace index=%d",
                        NineKeySyllableEditor.activeIndex
                    )
                    NineKeySyllableEditor.clear()
                    return
                }
                if (!session.isEmpty) {
                    deleteLastDigit()
                    return
                } else {
                    // 退格要动已经上屏的文字了：回选历史立刻作废，否则长按会按一张过期的
                    // 段表去删字（删错用户已经改好的内容）。
                    committedSections.clear()
                    val restored = undo.take(now)
                    if (restored != null) {
                        session.mirror(restored)
                        pickedSegmentation = null
                        publishLocalCandidates()
                        // The backspace was consumed by the undo; the engine must not also delete
                        // text behind the restored digit run.
                        return
                    }
                    // Graded long-press: 0-400 ms deletes a character (engine path below),
                    // 400-1200 ms a word, and beyond that a sentence.
                    if (now - lastBackspaceAtMs > 700) backspaceRunStartMs = now
                    lastBackspaceAtMs = now
                    val held = now - backspaceRunStartMs
                    if (held >= 1200) {
                        if (imeService()?.deleteSentenceBeforeCursor() == true) return
                    } else if (held >= 400) {
                        if (imeService()?.deleteWordBeforeCursor() == true) return
                    }
                }
            }
            action is KeyAction.ClearAllTextAction -> {
                // #5: long-press backspace clears the digit run immediately. Forwarding this to
                // the shared handler would open the editor's "全部删除" dialog, so the keyboard
                // consumes it here and only cancels the engine's composition.
                session.clear()
                pickedSegmentation = null
                selectedSegmentation = 0
                // 全部删除：已上屏的文字要被整体清掉，回选历史一起丢。
                committedSections.clear()
                imeService()?.postFcitxJob {
                    sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
                }
                publishLocalCandidates()
                return
            }
            else -> {
                session.clear()
                pickedSegmentation = null
            }
        }
        val commitLike = action is KeyAction.LocalCandidateAction ||
            action is KeyAction.CommitAction ||
            (action is KeyAction.SymAction &&
                (action.sym.sym == FcitxKeyMapping.FcitxKey_space ||
                    action.sym.sym == FcitxKeyMapping.FcitxKey_Return))
        super.onAction(action, source)
        // I 段：引擎候选/空格/回车也走同一段 input→commit 计时；markCommit 自身幂等。
        if (commitLike) NineKeyPerf.markCommit()
        // 快速连按：一次按键就要重算取词/切分/侧栏，连打时前面几帧的中间结果用户根本看不到，
        // 却把主线程塞满、后面按键排队（体感就是“越按越卡”）。数字键改为合并到下一帧只发布
        // 最新状态；提交/翻页/删除仍同步发布，保证上屏和候选条立刻一致。
        if (action is KeyAction.NineKeyAction) scheduleDigitPublish() else publishLocalCandidates()
    }

    private var digitPublishScheduled = false
    private var fixtureDigitActionNs = 0L
    private var fixtureFrameId = 0

    private fun fixtureTimingActive(): Boolean =
        org.fcitx.fcitx5.android.BuildConfig.DEBUG && FixtureTimingTrace.isEnabled() &&
            imeService()?.currentInputEditorInfo?.packageName == "org.fcitx.v058fixture"

    private fun scheduleDigitPublish() {
        if (fixtureTimingActive()) fixtureDigitActionNs = System.nanoTime()
        if (digitPublishScheduled) return
        digitPublishScheduled = true
        // The strip already coalesces its own frame. Publish the first digit
        // on the next loop turn so a fresh row need not wait through two vsyncs.
        if (digitBuffer.length == 1) post(publishDigits) else postOnAnimation(publishDigits)
    }

    private val publishDigits = Runnable {
        digitPublishScheduled = false
        val actionNs = fixtureDigitActionNs
        fixtureDigitActionNs = 0L
        if (isAttachedToWindow) publishLocalCandidates(actionNs)
    }

    private fun cancelDigitPublish() {
        if (!digitPublishScheduled) return
        removeCallbacks(publishDigits)
        digitPublishScheduled = false
        fixtureDigitActionNs = 0L
    }

    /**
     * T2: with one digit typed, the strip offers characters whose pinyin starts with the first
     * letter of that key (ABC → a), or with the letter the user picked in the left column.
     */
    /**
     * The base reading of a candidate: word pinyin comes from the full-pinyin table, a single
     * character from the lazily loaded handwriting table (which is also what tells 毒 from 夫
     * even though both live under the `38` key).
     */
    private fun readingOf(candidate: String): String? {
        if (candidate.length == 1) return charReadingTable?.get(candidate[0])
        val pinyin = fullPinyinOf(candidate) ?: return null
        return pinyin.substringBefore('\'').takeIf { it.isNotBlank() }
    }

    /**
     * 卡顿整改：`full.pinyinOf` 走 LRU（[readingCache]）。同一帧里同一个候选会被问三到四次
     * （[readingAwareCandidates]、[longestCandidateCode]、[readingOf]、[initialsOfWord]），
     * 直接查表就是几十上百次二分。缓存按词库代数失效，重载词库后自动重建。
     */
    private fun fullPinyinOf(word: String): String? {
        // The index shard and the later reading shard share a generation. A cold miss must not
        // shadow the newly published reading until the next dictionary reload.
        val generation = NineKeyLexicon.generation()
        val full = NineKeyLexicon.current()?.full ?: return null
        if (full === NineKeyFull.EMPTY) return null
        return readingCache.pinyin(word, generation) { candidate -> full.pinyinOf(candidate) }
    }

    /**
     * #2: initials of a candidate's *full* reading. [readingOf] intentionally returns only the
     * first syllable (used by the `du`/`fu` split filter), so word initials must come from the
     * full-pinyin column or every multi-syllable word looks like it starts with a single letter.
     */
    private fun initialsOfWord(word: String): String? {
        val reading = if (word.length == 1) {
            charReadingTable?.get(word[0])
        } else {
            fullPinyinOf(word)
        }
        return NineKeyReading.initials(reading)
    }

    /** Answers for one tapped syllable in the left column (`du` -> 毒/读/度/独/督). */
    private fun readingAwareCandidates(
        candidates: List<String>,
        buffer: String,
        readingForFilter: (String) -> String?,
    ): List<String> {
        val picked = pickedSegmentation ?: return candidates
        val reading = picked.syllables.firstOrNull()?.takeIf { it.isNotBlank() } ?: return candidates
        // 清单 2：多音节切分（mr = mo ren）只做词过滤；单字只对该长度 1 的切分有意义，
        // 否则会把被 initials 过滤掉的单字重新塞回候选，绕开左列选择。
        val exactSingle = NineKeyExactReading.eligible(buffer, reading, picked.syllables.size, NineKeyCandidateRules::encodeDigits)
        val exact = if (exactSingle) SingleSyllableChars.exactCharactersIfReady(reading)?.toHashSet() else null
        val ranked = NineKeyLocalCandidates.exactReadingExtra.value
            ?.takeIf { it.code == buffer && it.reading == reading }?.words.orEmpty()
        val readingChars = if (exactSingle) {
            val hidden = hiddenWords()
            (NineKeyCharacters.current()?.entries(buffer).orEmpty() + ranked).asSequence()
                .distinct()
                .filter { it !in hidden && NineKeyExactReading.matchesCharacter(it, reading, exact, readingOf(it)) }
                .take(8)
                .toList()
        } else {
            emptyList()
        }
        val matched = ArrayList<String>(candidates.size)
        val unknown = ArrayList<String>(candidates.size)
        for (word in candidates) {
            if (exactSingle && word.codePointCount(0, word.length) == 1) {
                if (NineKeyExactReading.matchesCharacter(word, reading, exact, readingOf(word))) matched += word
                continue
            }
            val candidateReading = readingForFilter(word)
            when {
                candidateReading == null -> unknown += word
                NineKeyInitialsFilter.matchesSegmentation(candidateReading, picked.syllables) -> matched += word
                // Unindexed words are a last resort only when no spelling can be verified.
            }
        }
        if (readingChars.isEmpty() && matched.isEmpty()) return unknown
        return (readingChars + matched).distinct()
    }

    private fun loadCharReadings(): Map<Char, String> {
        val map = HashMap<Char, String>(1 shl 14)
        runCatching {
            context.assets.open("handwriting/pinyin.tsv").bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val tab = line.indexOf('\t')
                    if (tab <= 0) return@forEach
                    val chars = line.substring(0, tab)
                    if (chars.length != 1 || map.containsKey(chars[0])) return@forEach
                    val syllable = normalizeSyllable(line.substring(tab + 1))
                    if (syllable.isNotEmpty()) map[chars[0]] = syllable
                }
            }
        }.onFailure { Timber.w(it, "nine-key: failed to load handwriting char readings") }
        return map
    }

    private fun normalizeSyllable(raw: String): String = buildString {
        for (ch in raw.lowercase()) {
            val base = when (ch) {
                'ā', 'á', 'ǎ', 'à' -> 'a'
                'ē', 'é', 'ě', 'è' -> 'e'
                'ī', 'í', 'ǐ', 'ì' -> 'i'
                'ō', 'ó', 'ǒ', 'ò' -> 'o'
                'ū', 'ú', 'ǔ', 'ù' -> 'u'
                'ǖ', 'ǘ', 'ǚ', 'ǜ', 'ü' -> 'v'
                'ń', 'ň', 'ǹ' -> 'n'
                'ḿ' -> 'm'
                else -> ch
            }
            if (base in 'a'..'z') append(base)
        }
    }

    private fun resetContextScoring() {
        NineKeyRanking.installBigramScorer(null)
        // 视图销毁时撤掉提交对加成：下一次 attach 会重新装，而静态对象不该长期持有键盘闭包。
        NineKeyRanking.installPairBonus(null)
        // 二.1：打分器本身留着（5.6 MB 的解析不必每次 detach/attach 重做），只让下一次 attach
        // 在它仍为空时再试一次加载。
        contextScorerLoadAttempted = false
    }

    /**
     * 二.1: 设置项 `candidate_enhancements/context_scoring`（默认开）。与 26 键共用同一个 pref
     * 文件与键，避免两套键盘的开关行为不一致。
     */
    private fun readContextScoringPref(): Boolean = runCatching {
        val prefs = context.getSharedPreferences(CandidateChipDensity.PREF_FILE, Context.MODE_PRIVATE)
        CandidateChipDensity.contextScoringEnabled(
            prefs.getBoolean(CandidateChipDensity.PREF_CONTEXT_SCORING, true)
        )
    }.getOrDefault(true)

    /**
     * 二.1: 在后台线程解析 bigram 模型：解析完成前候选条保持原序，完成后
     * post 回主线程重发一次当前候选，让这一屏立刻看到上下文加成（与 [lexiconReadyListener] 的
     * 「表就绪后 republish」是同一套路）。
     */
    private fun warmContextScorer() {
        if (!contextScoringOn || contextScorer != null || contextScorerLoadAttempted) return
        contextScorerLoadAttempted = true
        Thread({
            val loaded = runCatching { ContextScorerLoader.open(context) }.getOrNull()
                ?: return@Thread
            contextScorer = loaded
            post { if (isAttachedToWindow) publishLocalCandidates() }
        }, "ninekey-context-scorer").start()
    }

    /** 候选主路径用的打分器；设置项关闭或模型未就绪时返回 null（= 原序）。 */
    private fun activeContextScorer(): ContextScorer? =
        if (contextScoringOn) contextScorer else null

    /**
     * 2.5: when no full-syllable segmentation exists (e.g. 97 for 战双), still give the left column
     * a readable shorthand: for every digit pick the initial of its most frequent syllable.
     */
    private fun fallbackInitials(buffer: String): String {
        val syllables = NineKeySyllables.current() ?: return ""
        return NineKeyShorthand.initials(buffer, syllables)
    }

    /**
     * Letters the user has actually typed, for the "press return without picking a candidate" path.
     *
     * The chosen split is the source of truth: it is exactly the pinyin the strip displayed. The
     * shorthand initials and the raw digit run are fallbacks for splits the segmenter cannot name.
     */
    /** 输出键要上屏的原文：宿主 composing → 本地预览 preedit → 分词 preedit。 */
    private fun outputPreeditText(): String {
        imeService()?.appliedHostComposition()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        NineKeyLocalCandidates.preedit()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return rawPinyinText().trim()
    }

    private fun rawPinyinText(): String {
        // `InputConnection` has no composing-text getter; the keyboard's own split is the source of
        // truth here (it is exactly what the strip shows), with shorthand/digits as fallbacks.
        val chosen = pickedSegmentation ?: segmentations.getOrNull(selectedSegmentation)
        val preedit = chosen?.preedit?.replace(" ", "")?.lowercase().orEmpty()
        if (preedit.isNotEmpty()) return preedit
        val initials = fallbackInitials(digitBuffer).replace(" ", "")
        return initials.ifEmpty { digitBuffer }
    }

    /**
     * #1: letters a mixed run stands for (`45539` -> `hljdx`), taken from the fallback split.
     * The previous compact form echoed the raw digits, which made the left column look like a
     * number pad once no full-syllable split existed.
     */
    private fun mixedLetters(source: List<NineKeySegmenter.Segmentation>): String? =
        source.firstOrNull()?.syllables?.joinToString("")?.takeIf { it.isNotEmpty() }

    /**
     * 任务 3：无法识别的多字母输入要能原样上屏。优先使用混合切分给出的字母
     * （`hljdx`），其次用每个按键最常用音节的首字母，最后才退回数字串。
     */
    private fun literalCandidate(buffer: String): String {
        mixedLetters(segmentations)?.replace(" ", "")?.takeIf { it.isNotEmpty() }?.let { return it }
        fallbackInitials(buffer).replace(" ", "").takeIf { it.isNotEmpty() }?.let { return it }
        return buffer
    }

    /**
     * B: partial-pinyin hint for an incomplete run (`5328539 -> ke bu ke y`), taken from the
     * full-pinyin table's best prefix completion. Returns null when the run is not a prefix of any
     * full-pinyin entry.
     */
    private fun fullHint(buffer: String): String? {
        val lexicon = NineKeyLexicon.current() ?: return null
        val words = ArrayList<String>(1)
        val pinyins = ArrayList<String>(1)
        lexicon.full.appendPrefix(buffer, words, pinyins, 1)
        val pinyin = pinyins.firstOrNull() ?: return null
        return lexicon.full.partialHint(buffer, pinyin).takeIf { it.isNotEmpty() }
    }

    /** The selected segmentation first; the remaining beams keep the DP order. */
    private fun orderedSegmentations(
        source: List<NineKeySegmenter.Segmentation>,
    ): List<NineKeySegmenter.Segmentation> {
        if (source.isEmpty()) return emptyList()
        val index = selectedSegmentation.coerceIn(0, source.lastIndex)
        return buildList(source.size) {
            add(source[index])
            source.forEachIndexed { i, segmentation ->
                if (i != index) add(segmentation)
            }
        }
    }

    private fun selectSegmentation(index: Int) {
        if (segmentations.isEmpty()) return
        // The 「更多」 panel can hand back an index computed against a segment list that was
        // rebuilt while the popup was open; keep the whole path defensive so a stale tap
        // degrades to "no change" instead of taking the IME process down.
        runCatching { applySegmentation(index) }.onFailure { t ->
            timber.log.Timber.e(t, "nine-key split select failed index=%d segments=%d", index, segmentations.size)
            runCatching {
                org.fcitx.fcitx5.android.core.DebugBus.record(
                    "ninekey.split",
                    "select index=$index segments=${segmentations.size} ${t::class.java.simpleName}: ${t.message}",
                )
            }
        }
    }

    private fun applySegmentation(index: Int) {
        if (segmentations.isEmpty()) return
        val chosen = displayedSegmentations.getOrNull(index)
        val raw = chosen?.let { row ->
            segmentations.indexOfFirst { it == row }.takeIf { it >= 0 }
        } ?: index
        selectedSegmentation = raw.coerceIn(0, segmentations.lastIndex)
        pickedSegmentation = segmentations.getOrNull(selectedSegmentation)
        // #2: filter the candidate page with this split's own initials, not the display string.
        pickedInitials = NineKeyInitialsFilter.apply(digitBuffer, chosen?.initials.orEmpty())
            .takeIf { it.isNotEmpty() }
        // m02501 C: remember the split's full reading so `gan ba` and `gao ba` stay distinct.
        pickedReading = chosen?.preedit?.replace(" ", "")?.lowercase()?.takeIf { it.isNotEmpty() }
        scheduleExactReading(chosen?.syllables?.size ?: 0)
        org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(sideColumn)
        // Optimistic switch: reorder the chips already on screen, then let the full publish
        // (which may re-rank for the split) replace them on the next frame.
        pickedSegmentation?.let { chosen ->
            val split = chosen.preedit.replace(" ", "")
            val current = NineKeyLocalCandidates.texts()
            val matching = current.filter {
                readingOf(it)?.replace(" ", "")?.startsWith(split) == true
            }
            if (matching.isNotEmpty()) {
                NineKeyLocalCandidates.reorderTo(matching + current.filterNot { it in matching })
            }
        }
        post {
            // B：点选一行切分 = 新的输入指纹。旧候选池与取词缓存都不可信，必须先作废再重算，
            // 否则 `gan ba` 之后条上仍是点之前那一池（只靠过滤旧池是不够的）。
            candidatePool.invalidate()
            invalidateCandidateMemo()
            if (isAttachedToWindow) publishLocalCandidates()
        }
    }

    private fun scheduleExactReading(syllableCount: Int) {
        val epoch = ++exactReadingEpoch
        NineKeyLocalCandidates.clearExactReadingExtra()
        val code = digitBuffer
        val reading = pickedReading
        val eligible = NineKeyExactReading.eligible(code, reading, syllableCount, NineKeyCandidateRules::encodeDigits)
        if (!eligible) return
        val service = imeService() ?: return
        val connection = service.currentInputConnection ?: return
        val request = NineKeyExactReading.Request(epoch, service.inputSessionId, connection,
            service.directEditGeneration, code, requireNotNull(reading))
        expandedRecall.lookupExact {
            val result = runCatching {
                if (SingleSyllableChars.hasReading(request.reading))
                    SingleSyllableChars.charsOf(request.reading, NineKeyExactReading.LIMIT)
                else emptyList()
            }.getOrDefault(emptyList())
            exactReadingMain.post {
                val current = NineKeyExactReading.current(request, exactReadingEpoch, service.inputSessionId,
                    service.currentInputConnection, service.directEditGeneration, digitBuffer, pickedReading)
                val codeCurrent = NineKeyLocalCandidates.code() == request.code
                val nineKey = org.fcitx.fcitx5.android.data.prefs.AppPrefs.getInstance().internal.nineKeyKeyboard.getValue()
                if (current && codeCurrent && nineKey) {
                    NineKeyLocalCandidates.setExactReadingExtra(request.code, request.reading, result)
                    if (isAttachedToWindow && result.isNotEmpty()) {
                        lastPublishSignature = null
                        publishLocalCandidates()
                    }
                }
            }
        }
    }

    /** B: vertical swipe on the column asks for the adjacent displayed split. */
    private fun swipeSegmentation(delta: Int) {
        val shown = displayedSegmentations
        if (shown.size <= 1) return
        val current = shown.indexOfFirst { it == segmentations.getOrNull(selectedSegmentation) }
        val target = (current + delta).coerceIn(0, shown.lastIndex)
        if (target == current) return
        selectSegmentation(target)
    }

    /** A: persist the lock for this digit run; tapping a locked split again removes it. */
    private fun lockSegmentation(row: NineKeySideSegmentation) {
        if (row.initials.isEmpty() || digitBuffer.isEmpty()) return
        val locked = NineKeySegmentationPrefs.isLocked(context, digitBuffer, row.initials)
        if (locked) {
            NineKeySegmentationPrefs.unlock(context, digitBuffer)
        } else {
            NineKeySegmentationPrefs.lock(context, digitBuffer, row.initials)
        }
        selectedSegmentation = row.rawIndex.coerceIn(0, segmentations.lastIndex)
        pickedSegmentation = segmentations.getOrNull(selectedSegmentation)
        org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(sideColumn)
        // B：锁定/解锁切分同样换了一档输入，旧池整池作废后再重算。
        candidatePool.invalidate()
        invalidateCandidateMemo()
        publishLocalCandidates()
    }

    /** G: the `6/6` counter - commit the whole run literally and clear it. */
    private fun commitWholeRun() {
        val raw = digitBuffer
        if (raw.isEmpty()) return
        val letters = mixedLetters(segmentations)
            ?: fallbackInitials(raw).replace(" ", "").ifEmpty { raw }
        val request = commits.request(
            letters,
            raw,
            NineKeyCommitPipeline.Source.LOCAL_CHIP,
        ) ?: return
        val previousSegmentation = selectedSegmentation
        val previousContext = lastCommittedWord
        commits.dispatch(request) {
            // 整串上屏也是一「段」：长按时能回到它重新切分。
            rememberCommittedSection(raw, letters)
            clearLocalState("commit-all")
            imeService()?.commitDirectText(letters) ?: onAction(KeyAction.CommitAction(letters))
            NineKeyPerf.markCommit()
            DebugBus.record(
                DebugBus.Level.INFO,
                "ninekey.commit",
                "text=${letters.take(24)} len=${letters.length} raw=${raw.length}",
            )
            lastCommittedWord = letters
        }
    }

    /** L2: 1–9 → exact count, ≥10 → 9+ (badge only needs this tier). */
    private fun countCandidatesForInitials(initials: String): Int {
        if (initials.isEmpty()) return 0
        val code = NineKeyCandidateRules.encodeDigits(initials)
        if (code.isEmpty()) return 0
        val lexicon = NineKeyLexicon.current() ?: return 0
        return segmentationCountCache.getOrPut(code) {
            val sink = ArrayList<String>(32)
            var count = lexicon.index.appendWords(code, sink, 32)
            if (count < 32) count += lexicon.full.appendPrefix(code, sink, null, 32 - count)
            if (count < 32) count += lexicon.phrases.appendWords(code, sink, 32 - count)
            count
        }
    }

    private fun longestCandidateCode(candidates: List<String>): Int {
        var longest = digitBuffer.length
        candidates.take(12).forEach { word ->
            val reading = readingOf(word).orEmpty()
            if (reading.isNotEmpty()) {
                longest = maxOf(longest, NineKeyCandidateRules.encodeDigits(reading).length)
            }
        }
        return longest
    }

    /**
     * Deletes one digit of the current nine-key run and republishes the local candidates.
     *
     * Exposed for the expanded candidate window: while expanded that window owns the Backspace
     * key, but the digit run lives in this keyboard's session. Returns false when the run is
     * already empty, so the caller can forward the Backspace to the engine (the engine then
     * deletes a real character or its own composition).
     */
    override fun deleteLastDigit(): Boolean {
        if (session.isEmpty) return false
        val before = digitBuffer
        session.backspace()
        selectedLetter = null
        selectedSegmentation = 0
        pickedSegmentation = null
        pickedInitials = null
        sideReading = sideReading?.afterBackspace(session.digits)
        pickedReading = sideReading?.syllables?.joinToString("")
        localSyllableOverride = null
        invalidateCandidateMemo()
        // Same undo arm as the keyboard Backspace: the last digit of a run is recoverable once.
        if (session.isEmpty) undo.remember(before, SystemClock.uptimeMillis())
        publishLocalCandidates(forceSideColumn = true)
        return true
    }

    /**
     * Commits the local candidate at [index] of the expanded list
     * ([NineKeyLocalCandidates.expandedTexts]). Exposed for the expanded candidate window so its
     * taps go through the keyboard's normal local-commit path (undo chip included) instead of an
     * adapter callback that only understands the strip's negative indices.
     */
    fun selectLocal(index: Int): Boolean = NineKeyLocalCandidates.commitAt(index)

    /** Text variant of [selectLocal] for callers that hold the chip label rather than its index. */
    override fun selectLocal(text: String): Boolean = NineKeyLocalCandidates.commit(text)

    /**
     * Step ② publishes the digit run's words, its syllable-separated preedit and the placeholder
     * chip (the raw run) to the shared candidate strip.
     */
    /** 忘记词汇后由候选栏调用，让本地候选立刻按新的隐藏表重算一次。 */
    fun refreshLocalCandidates() {
        hiddenCache = null
        // 隐藏表变了，候选记忆的键里虽然带了 hiddenWords 的身份哈希，但这里显式作废更稳。
        invalidateCandidateMemo()
        if (digitBuffer.isNotEmpty()) publishLocalCandidates()
    }

    private var hiddenCache: Set<String>? = null

    private var cachedFilterEnabled = false

    private var cachedSuggestEmoji = true

    private fun hiddenWords(): Set<String> {
        val enabled = HiddenCandidates.filteringEnabled
        val suggest = HiddenCandidates.suggestEmoji
        if (enabled == cachedFilterEnabled && suggest == cachedSuggestEmoji) hiddenCache?.let { return it }
        cachedSuggestEmoji = suggest
        cachedFilterEnabled = enabled
        return runCatching { HiddenCandidates.excluded() }
            .getOrElse { emptySet<String>() }
            .also { hiddenCache = it }
    }

    private fun prewarmSentenceDp() {
        if (!isAttachedToWindow || !session.isEmpty || !NineKeyPrefs.dpSentences(context)) return
        val snapshot = NineKeyLexicon.current() ?: return
        sentenceDpPrewarmer.request(snapshot, fixtureTimingActive()) {
            NineKeySentenceDecoder.computeDpSentences(DP_PREWARM_DIGITS, snapshot, null)
        }
    }

    /** 分段表头用的读音：`jin tian`（多字词取完整拼音并把音节分隔符换成空格）。 */
    private fun segmentReading(word: String): String? {
        if (word.isEmpty()) return null
        if (word.length == 1) return readingOf(word)
        return fullPinyinOf(word)?.replace('\'', ' ')
    }

    /**
     * P：分段本身（DP → greedy → mixed 兜底）。纯计算，结果由 [segmentationMemo] 复用。
     */
    private fun computeSegmentRun(buffer: String, syllables: NineKeySyllables): SegmentRun {
        // #9: DP first; if it explains the whole run keep its beams. Greedy and mixed splits
        // are only fallbacks, so a well-formed run never loses its ranked DP alternatives.
        val dp = prefixSession.segment(buffer, syllables,
            NineKeySegmenter.SegmentOptions(fuzzyMask = CorrectionPolicy.read(context,true).mask))
        if (dp.isNotEmpty()) return SegmentRun(dp, false)
        val greedy = NineKeySegmenter.segmentGreedy(buffer, syllables)
        if (greedy != null) return SegmentRun(listOf(greedy), false)
        val mixed = NineKeySegmenter.segmentMixed(buffer, syllables)
        return SegmentRun(mixed, mixed.isNotEmpty())
    }

    /** 分段缓存的键：数字串 + 音节表身份（换表后旧切分不能再用）。 */
    private fun segmentMemoLabel(buffer: String, syllables: NineKeySyllables): String =
        buffer + '|' + System.identityHashCode(syllables) + "|" + CorrectionPolicy.read(context,true).mask

    /**
     * P：取词结果的缓存。同一串的二次发布直接复用上一次的候选列表，不再重跑八表查询与
     * 逐候选读音编码。279 起保留最近 [CANDIDATE_MEMO_CAPACITY] 个键（退格再打回、左列回选），
     * 只缓存非空结果——空表往往只是词库还没就绪，缓存它会让候选条一直空着。
     */
    private fun cachedLocalCandidates(
        buffer: String,
        ordered: List<NineKeySegmenter.Segmentation>,
        lexicon: NineKeyLexicon.Snapshot?,
        probe: NineKeyLocalProbe?,
    ): List<String> {
        val key = lexicon?.let { buildCandidateMemoKey(buffer, ordered, it) }
        if (key != null) {
            candidateMemo.cachedValue(key)?.let {
                probe?.mark("memoHit")
                return it
            }
        }
        probe?.mark("memoMiss")
        val fresh = recall.localCandidates(
            selectedLetter, mixedFallback, lastCommittedWord, buffer, ordered, probe
        )
        if (key != null && fresh.isNotEmpty()) {
            candidateMemo.put(key, fresh)
        }
        return fresh
    }

    /**
     * 取词缓存的键：所有会改变结果的输入都要进来 —— 数字串、词库代数与表大小（换代/分片就绪）、
     * 选中切分与切分个数（[ordered] 的第一条由 selectedSegmentation 决定）、fuzzy 开关、前文、
     * 单选字母页、隐藏词集合（「忘记词汇」）。
     */
    private fun buildCandidateMemoKey(
        buffer: String,
        ordered: List<NineKeySegmenter.Segmentation>,
        lexicon: NineKeyLexicon.Snapshot,
    ): String = buildString(64) {
        append(buffer)
        append('|').append(NineKeyLexicon.generation())
        append('|').append(lexicon.index.size)
        append('|').append(lexicon.full.size)
        append('|').append(ordered.size)
        append('|').append(selectedSegmentation)
        append('|').append(CorrectionPolicy.read(context,true).hashCode())
        append('|').append(lastCommittedWord?.hashCode() ?: 0)
        append('|').append(selectedLetter?.code ?: -1)
        // B：左列点选的切分/拼音会改变取词顺序（orderedForPicks），缓存的键必须带上它们，
        // 否则点完 `gan ba` 还会拿到点之前那一池。
        append('|').append(pickedSegmentation?.initials)
        append('|').append(pickedInitials)
        append('|').append(pickedReading)
        sideReading?.let { append('|').append(it.preview) }
        append('|').append(System.identityHashCode(hiddenWords()))
        // 审计补丁 ③：取词路径会用 NineKeyUsage.ranking(buffer) 把「反复选过的词」提前（F1/F7）。
        // 每次按键都把那 6 个词 join 成字符串会白白分配；改为读全局 revision（有上屏/清空即 +1），
        // 失效语义不变，热路径只剩一次 volatile 读。
        append('|').append(NineKeyUsage.revision())
    }

    /** 上屏、忘记词汇、词库换代之后取词结果不再可信。 */
    private fun invalidateCandidateMemo() {
        candidateMemo.invalidate()
    }

    /**
     * Signature of the last full publish. Everything the strip/side column shows is a pure
     * function of these inputs, so a second publish with an identical signature can be skipped
     * entirely. Rapid typing fires several publishes per keystroke (the key itself, the ready
     * listener, the DP result, the segmentation plan); only the first one changes anything.
     */
    private var lastPublishSignature: String? = null

    /**
     * B：本条候选的唯一池。只要 [publishSignature] 变了，旧池立即作废、整轮重算，绝不把
     * 上一串的候选留在条上（`wuyu` 出「徐徐 / 专题研讨」就是旧池复用）。
     */
    private val candidatePool = NineKeyCandidatePoolStore()

    private var adaptiveJob: Job? = null
    private var adaptiveCode = ""
    private var adaptivePolicy: CorrectionPolicy? = null
    private var adaptiveHits = emptyList<AdaptiveCorrection.Hit>()
    private var adaptiveEpoch = 0L

    private fun resetAdaptive() {
        adaptiveJob?.cancel()
        adaptiveJob = null
        adaptiveEpoch++
        adaptiveCode = ""
        adaptiveHits = emptyList()
    }

    // Main-thread snapshot only. Keep the completed code, even for empty
    // results, so a DP refresh or our own publication cannot resubmit it.
    private fun corrections(code: String, eligible: Boolean): List<AdaptiveCorrection.Hit> {
        val service = imeService()
        val connection = service?.currentInputConnection
        if (!eligible || code.length !in 4..64 || service == null || connection == null ||
            !isAttachedToWindow || !NeighborCorrection.enabled(context) ||
            org.fcitx.fcitx5.android.input.PasswordFieldPolicy.isPassword(service.currentInputEditorInfo)) {
            if (adaptiveCode.isNotEmpty()) resetAdaptive()
            return emptyList()
        }
        val policy = CorrectionPolicy.read(context,true)
        if (adaptiveCode == code && adaptivePolicy == policy) return adaptiveHits
        adaptivePolicy = policy
        resetAdaptive()
        adaptiveCode = code
        val epoch = adaptiveEpoch
        val editor = service.inputSessionId
        val edit = service.directEditGeneration
        val personal = currentLearningSession() != null
        adaptiveJob = AdaptiveCorrection.schedule(
            service.lifecycleScope, context, code, lastCommittedWord.takeIf { personal }, personal, policy, nine = true
        ) { hits ->
            if (epoch != adaptiveEpoch) return@schedule
            if (!isAttachedToWindow || digitBuffer != code || service.inputSessionId != editor ||
                service.currentInputConnection !== connection || edit != service.directEditGeneration ||
                policy != CorrectionPolicy.read(context,true) || personal != (currentLearningSession() != null)) {
                resetAdaptive()
                return@schedule
            }
            adaptiveHits = hits
            if (hits.isNotEmpty()) {
                lastPublishSignature = null
                candidatePool.invalidate()
                publishLocalCandidates()
            }
        }
        return emptyList()
    }

    private val pendingSyllables = NineKeySyllables(emptyMap())

    private fun publishSignature(buffer: String): String {
        val lexicon = NineKeyLexicon.current()
        return NineKeyCandidatePoolStamp.of(
            buffer = buffer,
            generation = NineKeyLexicon.generation(),
            indexSize = lexicon?.index?.size ?: 0,
            fullSize = lexicon?.full?.size ?: 0,
            selectedSegmentation = selectedSegmentation,
            selectedLetter = selectedLetter?.code ?: -1,
            pickedInitials = pickedInitials,
            pickedReading = pickedReading,
            pickedSplit = pickedSegmentation?.initials,
            hiddenIdentity = System.identityHashCode(hiddenWords()),
            usageRevision = NineKeyUsage.revision(),
            dpBuffer = plans.dpCacheBuffer,
            dpSize = plans.dpCacheResult.size,
            planRevision = plans.planRevision,
        ) + when {
            lexicon == null -> "|loading"
            buffer.length in 4..64 -> "|${CorrectionPolicy.read(context, true)}"
            else -> "|literal"
        }
    }

    /**
     * B：九键唯一候选池。条与展开窗都从这里取（`words` 与 `emoji` 已分开），不再各自拍一份
     * 临时列表。必须在主线程调用：内部会触发一次 publish（重算/复用由 stamp 决定）。
     */
    internal suspend fun buildPool(): NineKeyCandidatePool {
        publishLocalCandidates()
        return candidatePool.pool ?: NineKeyCandidatePool(stamp(), emptyList())
    }

    /** B：当前输入的候选指纹（与 [candidatePool] 的 stamp 同源）。 */
    internal fun stamp(): String = publishSignature(NineKeyCandidateRules.digitsOnly(digitBuffer))

    private fun noteFixtureCandidateFrame(actionNs: Long) {
        if (!fixtureTimingActive()) return
        val id = ++fixtureFrameId
        val publicationUs = (System.nanoTime() - actionNs) / 1_000
        FixtureTimingTrace.log("G63Frame", "id=$id publicationUs=$publicationUs")
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q || !isHardwareAccelerated) return
        val observer = viewTreeObserver
        if (!observer.isAlive) return
        observer.registerFrameCommitCallback {
            if (id != fixtureFrameId || !fixtureTimingActive()) return@registerFrameCommitCallback
            val submissionUs = (System.nanoTime() - actionNs) / 1_000
            FixtureTimingTrace.log("G63Frame", "id=$id submissionUs=$submissionUs")
        }
    }

    private fun publishLocalCandidates(
        fixtureActionNs: Long = 0L,
        forceSideColumn: Boolean = false,
    ) {
        cancelDigitPublish()
        val buffer = NineKeyCandidateRules.digitsOnly(digitBuffer)
        if (adaptiveCode.isNotEmpty() && adaptiveCode != buffer) resetAdaptive()
        NineKeyLocalCandidates.exactReadingExtra.value?.let {
            if (it.code != buffer || it.reading != pickedReading) NineKeyLocalCandidates.clearExactReadingExtra()
        }
        if (buffer.isNotEmpty()) isActive = true
        // 用户反馈 ②③：九键的 preedit 在本地音节串阶段引擎侧是空的，右列两态改由本地 buffer
        // 驱动；否则 onPreeditUpdate(text) 的 text.isEmpty() 会一直把图标画成「空闲」。
        refreshRightColumnKey(composing = buffer.isNotEmpty())
        // 整条候选快照复用：签名不变就不重算、不重画。空串（上屏/清空后）永远放行，避免把
        // “清空候选条”这种一次性状态也跳掉；音节高亮切换用 forceSideColumn 绕过它。
        if (buffer.isNotEmpty()) {
            val signature = publishSignature(buffer)
            if (!forceSideColumn && signature == lastPublishSignature &&
                candidatePool.stampMatches(signature) &&
                NineKeySessionRetention.canReuseStrip(buffer, NineKeyLocalCandidates.code(),
                    NineKeyLocalCandidates.texts().isNotEmpty(), NineKeyLocalCandidates.isPredictionPage())
            ) return
            if (!candidatePool.stampMatches(signature)) {
                // B：输入指纹变了（buffer / 点选切分 / 隐藏词 / 词库换代 / DP 结果）→ 旧池作废，
                // 取词缓存一并失效，这一轮必须整池重算。
                candidatePool.invalidate()
                invalidateCandidateMemo()
            }
            lastPublishSignature = signature
        } else {
            lastPublishSignature = null
            candidatePool.invalidate()
        }
        // I: start the timer once per digit run, before segmentation/publish work, not on every
        // republish (a commit would otherwise reset the measurement it just ended).
        if (buffer.isNotEmpty() && buffer != perfInputBuffer) {
            perfInputBuffer = buffer
            NineKeyPerf.beginInput()
        }
        // A finished run publishes an empty buffer once; the next run must start a fresh timer
        // even when it happens to reuse the same digits.
        if (buffer.isEmpty()) perfInputBuffer = null
        val syllables = NineKeySyllables.current() ?: pendingSyllables
        val selection = sideReading
        if (selection != null) {
            if (selection.validFor(buffer) && pickedReading == selection.syllables.joinToString("")) {
                if (adaptiveCode.isNotEmpty()) resetAdaptive()
                if (publishSideReading(selection)) return
            }
            sideReading = null
        }
        // P：分段 DP（13 位串要试几百条音节边）改为按「数字串 + 音节表」单槽复用。一次按键里
        // 发布会被重发多次（预测/整句 DP/分词计划就绪），这些重发的切分完全相同，不该重跑 DP。
        val segmentRun = if (buffer.isEmpty() || syllables === pendingSyllables) {
            SegmentRun(emptyList(), false)
        } else {
            NineKeyPerf.timedMicros("publish.segment") {
                segmentationMemo.get(segmentMemoLabel(buffer, syllables)) {
                    computeSegmentRun(buffer, syllables)
                } ?: SegmentRun(emptyList(), false)
            }
        }
        mixedFallback = segmentRun.mixed
        segmentations = segmentRun.segmentations
        val restoredSplit = pickedSegmentation
        if (restoredSplit != null &&
            segmentations.none { it == restoredSplit } &&
            NineKeyPreviewText.exactSegmentation(buffer, restoredSplit.preedit) != null
        ) {
            segmentations = segmentations + restoredSplit
        }
        // #1/#2: the letters a mixed run stands for are derived from the words it produced, not
        // from a single representative letter per key and not from the raw digits.
        val ordered = NineKeySegmenter.preferAbbreviations(orderedSegmentations(segmentations))
        // #2: the left column keeps the DP order; selecting a row only highlights it.
        val displayOrder = NineKeySegmenter.preferAbbreviations(segmentations)
        // B：左列点选 `gan ba` / `hao ba` 之后必须按该拼音重算，而不是只过滤上一轮的池 —— 把那
        // 一行挪到取词顺序的最前面，取词本身就会按它的音节重新出词，过滤只作为附加收窄。
        val pickedSeg = pickedSegmentation?.takeIf { it in segmentations }
        val orderedForPicks = if (pickedSeg != null) {
            listOf(pickedSeg) + ordered.filterNot { it == pickedSeg }
        } else {
            ordered
        }
        val lexicon = NineKeyLexicon.current()
        // 卡顿整改：重复串提示只在 pure-repeat 时才会用到读音，但仍统一走 [readingCache]，
        // 保证同一帧里同一个词只查一次表。
        val pinyinLookup: (String) -> String? = { word -> fullPinyinOf(word) }
        val rawCandidates = if (buffer.isEmpty()) {
            emptyList()
        } else {
            // 卡顿整改：取词是整个 publish 里最贵的一段（8+ 次表查询 + 逐候选编码），单独计时。
            // P：同一串的二次发布（预测/整句 DP/分词计划就绪）复用上一次的取词结果。
            NineKeyPerf.timedMicros("publish.local") {
                val probe = if (org.fcitx.fcitx5.android.BuildConfig.DEBUG) {
                    NineKeyLocalProbe.start(imeService()?.currentInputEditorInfo?.packageName)
                } else null
                try {
                    cachedLocalCandidates(buffer, orderedForPicks, lexicon, probe)
                } finally {
                    probe?.finish()
                }
            }
        }
            // “忘记词汇”把词写进 HiddenCandidates，但本地候选是从词表重算的；不过滤的话下一次
            // 按键（甚至同一个 composition 的重画）就会把它又放回来。没有隐藏词时（绝大多数
            // 用户）直接复用同一个列表，省掉每键一次 filterNot 的分配。
            .let { words ->
                val hidden = hiddenWords()
                if (hidden.isEmpty()) words else words.filterNot { it in hidden }
            }
        val candidates = NineKeyInitialsHint.preferRepeatedCandidates(rawCandidates, buffer, pinyinLookup)
        // #3: after the user taps `du`/`fu`, show the candidates that actually read that way.
        // m02501 C: a split tap filters by that split's full reading (gan ba != gao ba), while a
        // letter/initials tap keeps the initials filter. Both run before the reading-aware pass.
        val explicitFilter = pickedReading ?: pickedInitials
        val selectedReadings = if (pickedSeg != null || explicitFilter != null) {
            NineKeyWholeWord.matchingReadings(
                lexicon?.full?.exactEntries(buffer).orEmpty(), pickedSeg?.syllables, explicitFilter
            )
        } else emptyMap()
        val commonIndex = org.fcitx.fcitx5.android.input.candidates.CommonReadings.current
        val fullReading: (String) -> String? = { word ->
            selectedReadings[word] ?: commonIndex.readingOf(word, buffer) ?: fullPinyinOf(word) ?: readingOf(word)
        }
        fun acceptsReading(word: String): Boolean = when {
            pickedSeg != null -> NineKeyInitialsFilter.matchesSegmentation(fullReading(word), pickedSeg.syllables)
            explicitFilter != null -> NineKeyInitialsFilter.matches(fullReading(word), explicitFilter)
            else -> true
        }
        // Single characters may have a second reading available only from the syllable table.
        val filteredCandidates = if (pickedSeg == null && explicitFilter != null) {
            candidates.filter(::acceptsReading)
        } else candidates
        val chosenParts = pickedSeg?.syllables?.takeIf { it.size > 1 && it == localSyllableOverride }
        val finalCandidates = if (chosenParts != null) {
            NineKeySideReading.matchingWords(
                chosenParts, filteredCandidates, selectedReadings, commonIndex.exactWords(buffer), hiddenWords(), fullReading
            ).ifEmpty { NineKeySideWords.composeReading(chosenParts).filterNot(hiddenWords()::contains) }
        } else readingAwareCandidates(filteredCandidates, buffer, fullReading)
        // 清单 3：long digit runs may be dates/phones/amounts rather than pinyin. The chips go
        // after the words; the map keeps the exact text to commit for each label.
        // 但九键的 buffer 永远是拼音的 T9 编码，不是用户按下的数字键（数字靠上滑直出或在
        // 数字键盘态输入），所以这里必须 literalDigits=false，否则 zhendehaoyonglema 会被
        // 当成 17 位数字印出 ¥94,363,342,696,645,362。
        val formatCandidates = NineKeyFormatCandidates.candidates(buffer, literalDigits = false)
        formatCommit.clear()
        formatCandidates.forEach { (label, action) ->
            formatCommit[label] =
                if (action == NineKeyFormatCandidates.Actions.PHONE) buffer else label
        }
        // 任务 3：多个字母无法识别时，把用户按下的字母串本身作为最后一个候选兜底。
        val continuationHint = session.continuation?.takeIf { buffer == digitBuffer && it.word !in hiddenWords() }
            ?.spelling?.replace(" ", "")?.takeIf { it.length == buffer.length && it.length <= 4 }
        val selectedMixed = if (pickedInitials != null && pickedSeg == null && pickedReading == null &&
            (segmentations.isEmpty() || mixedFallback || pickedInitials == continuationHint)) {
            if (buffer.length <= 4) {
                val matches = commonIndex.initialSelection(buffer, pickedInitials.orEmpty(), hiddenWords())
                val carry = session.continuation?.word?.takeIf { pickedInitials == continuationHint }
                if (carry == null) matches else listOf(carry) + matches.filterNot { it == carry }
            } else commonIndex.sideHints(buffer, hiddenWords()).filterValues { it == pickedInitials }.keys.toList()
        } else emptyList()
        val literalText = if (finalCandidates.isEmpty() && selectedMixed.isEmpty() && buffer.length >= 2) {
            literalCandidate(buffer)
        } else {
            null
        }
        val literalLabel = literalText?.let { "$LITERAL_CANDIDATE_PREFIX$it" }
        val initialsHints = if (finalCandidates.isEmpty()) {
            emptyList()
        } else {
            NineKeyInitialsHint.forRun(finalCandidates, buffer, pinyinLookup)
        }
        val singleDigitPreedit = if (buffer.length == 1) {
            selectedLetter?.toString()
                ?: NineKeySideColumn.KEY_LETTERS[buffer[0]]?.firstOrNull()?.toString()
        } else null
        val incompletePreedit = if (buffer.length >= 4 && segmentations.isEmpty()) {
            fullHint(buffer)
        } else null
        // Emoji shorthand (75/sk → 🤔) goes to the tail only; Chinese candidates always stay first.
        val emoji = ArrayList<String>(2)
        val suggestEmoji = HiddenCandidates.suggestEmoji
        if (suggestEmoji && finalCandidates.isNotEmpty()) {
            NineKeyEmoji.current()?.append(buffer, emoji, 2)
        }        // D2: a split picked in the left column narrows the strip to its own words; the other
        // splits stay reachable from the expanded page instead of disappearing.
        val splitInitials = pickedSegmentation?.initials
        val splitPrefix = splitInitials.orEmpty()
        val splitWords = if (splitPrefix.isNotEmpty()) {
            finalCandidates.filter { it in selectedReadings || initialsOfWord(it).orEmpty().startsWith(splitPrefix) }
        } else {
            finalCandidates
        }
        val baseWords = if (splitWords.isEmpty()) finalCandidates else splitWords
        // 二.8: whole-sentence DP covers lead the strip (at most three), per-word words follow.
        val dpSentences = NineKeyPerf.timedMicros("publish.dpSync") {
            val hidden = hiddenWords()
            plans.dpSentenceCandidates(buffer).filter { it !in hidden && acceptsReading(it) }
        }
        val frequentExact = commonIndex.exactWords(buffer)
        // A learned winner or an attested full spelling is a whole-code result, not a
        // segment. Keep it through both merges even if a late sentence worker republishes.
        val learnedLeader = if (frequentExact.isEmpty() || pickedSeg != null || explicitFilter != null) null
            else runCatching { UserCandidateRanker.get(context).repeatedSelection(buffer, baseWords) }.getOrNull()
                ?.takeUnless { learned ->
                    syllables.entries(buffer).isEmpty() &&
                        NineKeyWholeWord.prefixOnly(learned, frequentExact)
                }
        val joined = NineKeyWholeWord.merge(learnedLeader, dpSentences, baseWords)
        val prioritized = if (learnedLeader == null) NineKeyWholeWord.promote(joined, frequentExact) else joined
        val visibleWords = if (prioritized.size > NineKeyResultLimits.TierQuotas.TOTAL_MAX) {
            prioritized.take(NineKeyResultLimits.TierQuotas.TOTAL_MAX)
        } else prioritized
        // Ambiguous digit pairs keep the emoji at the tail. Only an explicit
        // choice of initials can claim the old second-slot shortcut.
        val emojiIndex = if (suggestEmoji) NineKeyEmoji.current() else null
        val explicitEmoji = pickedInitials != null && pickedInitials == NineKeyEmoji.literalLetters(buffer)
        val dailyChoices = if (pickedSeg == null && pickedReading == null && pickedInitials == null) {
            NineKeyLexicon.current()?.full?.surfaceDailyChoice(buffer, visibleWords) ?: visibleWords
        } else visibleWords
        if (suggestEmoji && pickedSeg == null && pickedReading == null && pickedInitials == null) {
            NineKeyChoicePolicy.semanticEmoji(buffer)?.let { if (it !in emoji) emoji.add(0, it) }
        }
        val displayWords = if (explicitEmoji) emojiIndex?.pinSecondSlot(dailyChoices, buffer) ?: dailyChoices
            else dailyChoices
        if (explicitEmoji) emojiIndex?.shortAbbreviationEmoji(buffer)?.let { emoji.remove(it) }
        val otherWords = if (visibleWords === finalCandidates) {            emptyList()
        } else {
            // 卡顿整改：visibleWords 是 List，`in` 是线性查找，候选多时这一步是 O(n²)。
            val visibleSet = visibleWords.toHashSet()
            finalCandidates.filterNot { it in visibleSet }
        }
        // 左栏在「切分」状态下显示高亮行的拼音切分；这里把 DP/逐词得到的首个多字词换上去
        // （无语、喜欢、在干什么），用户不必再从切分拼写里猜这一行能出什么。
        // G73：整句候选（候选条第一条，17 位长串时会被 48dp 截成「找到工…」）不再进左栏；
        // 长度 >4、含 `/`、纯数字的文本也由策略统一丢弃。
        sideColumn.setActiveWord(
            NineKeySideColumnPolicy.activeWord(
                visibleWords.firstOrNull(),
                wholeSentence = dpSentences.firstOrNull(),
            )
        )
        val formatChips = formatCandidates.map { it.first }
        val published = when {
            literalLabel != null -> displayWords + emoji + literalLabel + formatChips
            emoji.isEmpty() -> displayWords + formatChips
            else -> displayWords + emoji + formatChips
        }
        NineKeyLocalCandidates.setLiteralFallback(literalText, literalLabel)
        NineKeyLocalCandidates.setPlaceholder(
            if (visibleWords.isEmpty() && buffer.isNotEmpty() && literalLabel == null) {
                buffer
            } else {
                null
            }
        )
        val previousLeader = if (NineKeyLocalCandidates.code() == buffer) {
            NineKeyLocalCandidates.texts().firstOrNull()
        } else null
        NineKeyLocalCandidates.setCode(buffer, localSyllableOverride?.joinToString("")
            ?: pickedReading ?: pickedInitials ?: pickedSeg?.syllables?.joinToString(""))
        // 二.9：长串先按「分词 | 候选」暴露每段候选。整句候选 (visibleWords) 仍然排在最前面，
        // 分段候选紧跟在后面，点某一段只上屏这一段、剩余数字继续留在 preedit 里（见 commitSegment）。
        // 没有分段时（大多数两三个字的短串）stripWords == published，行为与改动前完全一致。
        val cachedPlan = if (pickedSeg == null && explicitFilter != null) null else plans.segmentedPlan(buffer)
        val plan = if (pickedSeg == null) cachedPlan else cachedPlan?.restrictTo(pickedSeg.syllables, fullReading)
        val segmentChips = plan?.chips().orEmpty()
        val segmentWords = segmentChips.map { it.word }
        // E2：相邻片段合并成一条「额外候选」。输入取 plan 每段首词（不是 visibleWords，避免
        // 把已拼好的整句再拼一次），append 在整句/分段候选之后、formatChips 之前；首候选和
        // 既有顺序一律不动。合并候选必须走 Chip，点击只消费它覆盖的那两段数字（见 commitSegment）。
        val mergeChips = NineKeyPerf.timedMicros("local.merge") {
            NineKeyMergeChips.build(plan, buffer, segmentWords + published)
        }
        val publishedWithMerge = if (mergeChips.isEmpty()) {
            published
        } else {
            NineKeyMergeChips.insert(published, formatChips.size, mergeChips)
        }
        val combinedSegments = if (mergeChips.isEmpty()) segmentChips else segmentChips + mergeChips
        val wholeLeader = displayWords.firstOrNull()?.takeIf { word ->
            word == learnedLeader || word in frequentExact ||
                (segmentWords.isNotEmpty() && word.length > 1 && word in baseWords &&
                    fullPinyinOf(word)?.let { NineKeyCandidateRules.encodeDigits(it) } == buffer)
        }
        val stripWords = NineKeyWholeWord.merge(wholeLeader, segmentWords, publishedWithMerge)
        // Apply exact user shortcuts after sentence and segment merges, before publishing the
        // same list to the strip and expanded page. A shortcut always consumes the whole code.
        val selectedKey = pickedReading ?: pickedInitials ?: pickedSeg?.syllables?.joinToString("")
            ?: selectedLetter?.toString()?.takeIf { buffer.length == 1 }
        val shortcuts = org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.current
            .matches(buffer, hiddenWords(), selectedKey)
        val unpersonalized = if (selectedKey == null && pickedSegmentation == null && localSyllableOverride == null) {
            commonIndex.lookup(buffer, CorrectionPolicy.read(context,true))
                .withInitial(commonIndex.externalInitial(buffer, ::fullPinyinOf))
                .withInitial(commonIndex.appInitial(buffer,
                    org.fcitx.fcitx5.android.input.candidates.HotwordCandidates.prominentApps()))
                .excluding(hiddenWords()).inContext(lastCommittedWord)
        } else if (selectedMixed.isNotEmpty()) {
            org.fcitx.fcitx5.android.input.candidates.CommonReadings.NONE.copy(abbreviated = selectedMixed)
        } else org.fcitx.fcitx5.android.input.candidates.CommonReadings.NONE
        val personal = shortcuts.isEmpty() && unpersonalized.words.isNotEmpty() &&
            currentLearningSession() != null
        val learnedShortcuts = if (personal && buffer.length in 2..8) {
            UserCandidateRanker.get(context).learnedInitials(buffer, commonIndex.initialWords(buffer), hiddenWords())
        } else emptyList()
        val familiar = if (unpersonalized.exact.isEmpty()) learnedShortcuts.take(3) else emptyList()
        val common = if (familiar.isEmpty()) unpersonalized else unpersonalized.copy(
            abbreviated = (familiar + unpersonalized.abbreviated).distinct(),
            priorityInitials = (familiar + unpersonalized.priorityInitials).distinct()
        )
        // A full first syllable plus initials outranks a long chain of single-letter guesses.
        // Do not replace a real full reading, a personal selection, or an ambiguous short code.
        val preferMixed = buffer.length >= 5 && wholeLeader == null &&
            common.abbreviated.singleOrNull()?.length?.let { it < buffer.length } == true &&
            stripWords.firstOrNull()?.length?.let { it >= buffer.length } == true
        // Keep real completions ahead of spelling corrections without losing alternate readings.
        val strongSpelling = buffer.length >= 5 && common.exact.isNotEmpty()
        val completions = if (strongSpelling) stripWords.filter { word ->
            word !in common.exact && common.exact.any { word.startsWith(it) && word.length <= it.length + 2 }
        }.take(4) else emptyList()
        val spellingWords = if (strongSpelling) stripWords.filterNot { word ->
            word != learnedLeader && word.length >= buffer.length && word !in common.exact &&
                word !in completions && word.all { it in '\u4e00'..'\u9fff' } &&
                fullReading(word)?.let { NineKeyCandidateRules.encodeDigits(it).startsWith(buffer) } != true
        } else stripWords
        val ranked = if (completions.isEmpty()) common else common.copy(exact = common.exact + completions)
        val mergedWords = ranked.merge(spellingWords, protectFirst = learnedLeader != null, preferMixed = preferMixed)
        val readings = syllables.entries(buffer)
        val contextWinner = if (personal && contextScoringOn) {
            NineKeyChoicePolicy.contextWord(lastCommittedWord, common.exact.ifEmpty { common.abbreviated }) { prev, word ->
                org.fcitx.fcitx5.android.data.lm.LmCache.cache.bonus(prev, word)
            }
        } else null
        val timeHint = if (contextWinner == null && learnedLeader == null && familiar.isEmpty() &&
            selectedKey == null && pickedSegmentation == null && localSyllableOverride == null
        ) NineKeyChoicePolicy.greeting(common.exact) {
            java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        } else null
        val initialLeader = if (shortcuts.isEmpty() && learnedLeader == null && common.words.isNotEmpty()) {
            NineKeyChoicePolicy.choose(buffer, mergedWords.firstOrNull(), common, contextWinner ?: timeHint,
                familiar.firstOrNull(), readings.isNotEmpty())
        } else null
        val combinedWords = if (initialLeader != null && initialLeader != mergedWords.firstOrNull()) {
            listOf(initialLeader) + mergedWords.filterNot { it == initialLeader }
        } else mergedWords
        val preliminary = org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.insert(
            PinnedCandidates.order(context, buffer, combinedWords), shortcuts
        )
        val shortcutWords = shortcuts.mapTo(hashSetOf()) { it.value }.apply { addAll(common.words) }

        val preferredSyllable = finalCandidates.firstOrNull()?.let(::readingOf)
        val directory = (pickedSegmentation
            ?: segmentations.firstOrNull { it.syllables.firstOrNull() == preferredSyllable }
            ?: ordered.firstOrNull())?.preedit
        val lockedReading = selectedKey != null || pickedSegmentation != null || localSyllableOverride != null ||
            learnedLeader != null || shortcuts.isNotEmpty() ||
            (readings.isNotEmpty() && PinnedCandidates.words(context, buffer).isNotEmpty())
        val dominant = readings.firstOrNull()?.takeIf {
            !lockedReading && common.exact.isEmpty() && buffer.length >= 2 &&
                preliminary.firstOrNull()?.length != 1 && it.frequency >= 80
        }?.syllable
        val fullSyllable = dominant ?: NineKeyPreviewText.fullSyllable(
            buffer, readings.singleOrNull()?.syllable,
            lockedReading || (buffer.length == 4 && common.exact.isNotEmpty())
        )
        val firstCandidateReading = fullSyllable ?: if (pickedSegmentation == null && pickedInitials == null) {
            preliminary.firstOrNull()?.let { commonIndex.readingOf(it, buffer) ?: segmentReading(it) }
        } else {
            null
        }
        val verifiedInitials = if (!lockedReading && fullSyllable == null && buffer.length >= 4 &&
            common.exact.isEmpty() && preliminary.firstOrNull()?.length == buffer.length) {
            commonIndex.initialsOf(preliminary.first(), buffer)
        } else null
        val computedPreview = verifiedInitials ?: NineKeyPreviewText.choose(
            digits = buffer,
            directory = directory,
            incompleteHint = incompletePreedit,
            singleKeyHint = singleDigitPreedit,
            initials = fallbackInitials(buffer).replace(" ", "").ifEmpty { null },
            firstCandidateReading = firstCandidateReading,
        )
        // r11 ②：本地重建的替换音节优先；长度和当前 digit 串对不上就作废，
        // 避免把上一次替换的旧串带到新输入里。
        val overrideText = localSyllableOverride?.joinToString(" ")
            ?.takeIf { it.replace(" ", "").length == buffer.length }
        if (overrideText == null) localSyllableOverride = null
        val preview = overrideText ?: computedPreview
        // The initials path can fill the entire strip even when the visible spelling is
        // a complete syllable. Resolve that syllable independently of abbreviation quotas.
        val exactChars = preview?.takeIf {
            buffer.length >= 2 && it.all { c -> c in 'a'..'z' } && t9Digits(it) == buffer
        }?.let { SingleSyllableChars.exactCharactersIfReady(it) }
            ?.let { chars -> val hidden = hiddenWords(); chars.filterNot { it in hidden } }.orEmpty()
        val narrowed = pickedSeg != null && exactChars.isNotEmpty()
        val alternatives = if (selectedKey == null && pickedSegmentation == null && overrideText == null) {
            SingleSyllableChars.otherReadings(buffer, preview).filterNot(hiddenWords()::contains)
        } else emptyList()
        val prefixes = if (overrideText != null && overrideText.contains(' ')) {
            // The spelling is locked. Offer only the selected first syllable as a partial
            // commit, never another whole word from a colliding digit bucket.
            NineKeyPrefixChoices.chips(buffer, overrideText, preliminary.firstOrNull(), hiddenWords(),
                shortcutWords, SingleSyllableChars::exactCharactersIfReady) { emptyList() }
        } else if (selectedKey == null && pickedSegmentation == null && overrideText == null &&
            exactChars.isEmpty() && buffer.length >= 3 && preliminary.isNotEmpty()) {
            val lead = preliminary.first()
            val mixedReading = if (lead in common.abbreviated && buffer.length >= 5)
                commonIndex.previewSpelling(lead, buffer) else null
            NineKeyPrefixChoices.chips(buffer, mixedReading ?: preview, lead, hiddenWords(),
                shortcutWords, SingleSyllableChars::exactCharactersIfReady, commonIndex::exactWords).ifEmpty {
                val hidden = hiddenWords()
                preliminary.asSequence().take(4).map { word ->
                    NineKeyPrefixChoices.partial(buffer, word, syllables, hidden,
                        shortcutWords, SingleSyllableChars::exactCharactersIfReady)
                }.firstOrNull { it.isNotEmpty() }.orEmpty()
            }.ifEmpty {
                if (literalLabel == null || explicitFilter != null || pickedInitials != null ||
                    preliminary.any { it != literalLabel }) emptyList()
                else NineKeyPrefixChoices.undecoded(buffer, syllables, hiddenWords(), shortcutWords,
                    SingleSyllableChars::exactCharactersIfReady)
            }
        } else emptyList()
        val primary = NineKeyExactReading.prioritize(exactChars, combinedWords, narrowed)
        val partials = NineKeyPrefixChoices.merge(primary, prefixes)
        val diversified = NineKeyExactReading.diversify(partials, alternatives)
        val conversational = if (lockedReading || buffer.length == 1) diversified
            else NineKeyExactReading.conversational(diversified, alternatives)
        // The single-syllable diversification pass can move a full homophone
        // off screen. Resolve the actual spelling, not another T9 collision.
        val alternate = if (selectedKey == null && pickedSegmentation == null && overrideText == null &&
            !narrowed && exactChars.isNotEmpty() && preview != null) {
            commonIndex.exactWords(preview).firstOrNull { it.length == 2 && it !in hiddenWords() }
        } else null
        val choices = if (alternate != null) {
            NineKeyExactReading.withAlternate(conversational, alternate)
        } else if (lockedReading || narrowed || (exactChars.isNotEmpty() && buffer.length >= 4)) conversational
            else NineKeyPrefixChoices.reserve(
                conversational, common, exactChars.isNotEmpty(), initialLeader ?: previousLeader, alternatives.size, buffer.length
            )
        val orderedChoices = if (choices === combinedWords) preliminary else
            org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.insert(
                PinnedCandidates.order(context, buffer, choices), shortcuts
            )
        val freeReading = selectedKey == null && pickedSegmentation == null && overrideText == null &&
            localSyllableOverride == null
        val supplement = freeReading && buffer.length in 2..6
        val longTail = freeReading && buffer.length in 7..8 && !narrowed && !lockedReading && common.gridOnly.isNotEmpty()
        val tail = if (supplement || longTail) commonIndex.extraInitials(buffer, orderedChoices, hiddenWords(), common.gridOnly)
            else emptyList()
        val expandedChoices = if (tail.isEmpty()) orderedChoices else orderedChoices + tail
        val withMixed = if (supplement && !narrowed && !lockedReading)
            commonIndex.reserveMixed(buffer, expandedChoices, hiddenWords()) else expandedChoices
        val reserve = if (supplement && !narrowed && !lockedReading && shortcuts.isEmpty() &&
            buffer.length <= 3 && PinnedCandidates.words(context, buffer).isEmpty()) {
            commonIndex.gridInitials(buffer, withMixed, hiddenWords(), lexicon?.rankedInitials.orEmpty())
        } else emptyList()
        val withInitials = if (reserve.isEmpty()) withMixed else
            NineKeyChoicePolicy.reserveLearned(withMixed, reserve, limit = reserve.size)
        shortcutWords.addAll(reserve)
        val rankedPublished = if (supplement && !narrowed && learnedShortcuts.isNotEmpty())
            NineKeyChoicePolicy.reserveLearned(withInitials, learnedShortcuts) else withInitials
        if (rankedPublished !== withInitials) shortcutWords.addAll(learnedShortcuts)
        val available = !narrowed && PinnedCandidates.words(context, buffer).isEmpty()
        val unclaimed = available && !lockedReading && shortcuts.isEmpty() && learnedShortcuts.isEmpty()
        val (presentation, longPairs, verifiedPrefixes, unchangedGrid) =
            NineKeyGridRanking(commonIndex, fullReading, ::hiddenWords).arrange(
                buffer, rankedPublished, common, prefixes, shortcutWords, previousLeader, wholeLeader,
                pickedInitials, NineKeyGridRanking.Eligibility(
                    retainMixed = available && !lockedReading && overrideText == null,
                    supplementGrid = unclaimed && supplement,
                    longPairs = available && (!lockedReading || pickedInitials?.length == 6) &&
                        pickedReading == null && pickedSeg == null && overrideText == null &&
                        learnedLeader == null && shortcuts.isEmpty(),
                    mixedPrefixes = unclaimed,
                ),
            )
        val carried = session.continuation?.takeIf {
            val selectedContinuation = continuationHint != null && pickedInitials == continuationHint &&
                pickedSeg == null && pickedReading == null && it.word in selectedMixed
            buffer == digitBuffer && (!lockedReading || selectedContinuation) && !narrowed &&
                overrideText == null && it.word !in hiddenWords()
        }
        val withContinuation = if (carried == null) {
            if (lockedReading || narrowed || overrideText != null || learnedShortcuts.isNotEmpty() ||
                PinnedCandidates.words(context, buffer).isNotEmpty()
            ) presentation else commonIndex.restoreEvidence(presentation, common)
        } else {
            shortcutWords.add(carried.word)
            val promoted = listOf(carried.word) + presentation.filterNot { it == carried.word }
            org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.insert(
                PinnedCandidates.order(context, buffer, promoted), shortcuts
            )
        }
        val visible = HiddenCandidates.filterWords(withContinuation)
        val recalledWords = if (buffer.length >= 5 && carried == null && unclaimed && overrideText == null) {
            val completion = commonIndex.longCompletion(buffer, longPairs, visible.firstOrNull())
            commonIndex.orderAlternatives(visible, completion, common, shortcutWords)
        } else visible
        val move = if (carried == null && !lockedReading && !narrowed && shortcuts.isEmpty() && overrideText == null &&
            currentLearningSession() != null && PinnedCandidates.words(context, buffer).isEmpty())
            UserCandidateRanker.get(context).sharedMove(recalledWords, buffer)?.takeUnless { (from, to) ->
                to == 0 && exactChars.isEmpty() && common.prefixOnly(recalledWords[from])
            } else null
        alternate?.let(shortcutWords::add)
        shortcutWords.addAll(tail)
        shortcutWords.addAll(alternatives)
        val (assembledWords, assembledChips, focusedTail) = NineKeyPublication.assemble(
            buffer, recalledWords, move, literalLabel, commonIndex,
            freeReading && !narrowed && !lockedReading && shortcuts.isEmpty() && available,
            hiddenWords(), shortcutWords, carried?.word,
            NineKeyPublication.Sources(verifiedPrefixes, prefixes, combinedSegments, longPairs, exactChars,
                if (carried == null) emptySet() else
                    (PinnedCandidates.words(context, buffer) + learnedShortcuts + shortcuts.map { it.value }).toSet())
        )
        // A late automatic segment can duplicate a complete reading. Keep one
        // full-run ticket for that label. Explicit segment choices stay untouched.
        val peers = ArrayList<String>(8)
        val spellings = ArrayList<String>(8)
        if (freeReading && available && !focusedTail && carried == null && buffer.length in 4..6 &&
            shortcuts.isEmpty() && exactChars.isEmpty() && NineKeySyllableEditor.activeIndex < 0) {
            lexicon?.full?.appendExact(buffer, peers, spellings, max = 8)
        }
        val allSegmentChips = if (peers.isEmpty()) assembledChips else assembledChips.filterNot {
            it.word.length == 2 && it.word in peers && readingDigits(it.word) == buffer
        }
        val qualityOrder = if (freeReading && !narrowed && !lockedReading && !focusedTail &&
            carried == null && move == null &&
            frequentExact.isNotEmpty() && PinnedCandidates.words(context, buffer).isEmpty()) {
            org.fcitx.fcitx5.android.input.candidates.CandidateQuality.order(
                assembledWords, frequentExact,
                { assembledWords[it] in dpSentences && assembledWords[it] !in baseWords },
                { assembledWords[it] in baseWords },
                { assembledWords[it] in learnedShortcuts || assembledWords[it] in shortcutWords ||
                    allSegmentChips.any { chip -> chip.word == assembledWords[it] } })
        } else null
        val qualityRanked = qualityOrder?.map { assembledWords[it] } ?: assembledWords
        val balanced = if (buffer.length == 4 && freeReading && unclaimed && !focusedTail &&
            carried == null && move == null)
            commonIndex.balanceFourDigits(buffer, qualityRanked, common) { word ->
                allSegmentChips.any { it.word == word }
            } else qualityRanked
        // Corrections consume the entire digit run. Never reinterpret a
        // segment chip, a literal label or an existing native word as one.
        val hits = corrections(buffer, freeReading && available && shortcuts.isEmpty() &&
            !focusedTail && carried == null && NineKeySyllableEditor.activeIndex < 0 && formatChips.isEmpty())
        val (corrected, added) = NineKeyCorrections.merge(buffer, balanced, hits,
            blocked = { word -> HiddenCandidates.isHidden(word) || word == literalLabel ||
                allSegmentChips.any { it.word == word } },
            protected = { head -> move != null || !unclaimed || wholeLeader != null || frequentExact.isNotEmpty() ||
                common.abbreviated.isNotEmpty() || head in shortcutWords || readingDigits(head) == buffer ||
                (allSegmentChips.any { it.word == head } &&
                    !(buffer.length >= 12 && head.length == 1 && hits.firstOrNull()?.strong == true &&
                        hits.first().word.length >= 4 && !hits.first().abbreviated)) })
        // Reserve after grid, continuation, quality and correction merges. Earlier
        // promotions alone are lost when the visible rows are assembled again.
        val verified = if (lexicon != null && available && buffer.length in 2..6 &&
            !focusedTail && carried == null && move == null && learnedLeader == null &&
            learnedShortcuts.isEmpty() && shortcuts.isEmpty() && pickedReading == null &&
            pickedSeg == null && overrideText == null && localSyllableOverride == null &&
            NineKeySyllableEditor.activeIndex < 0 && (pickedInitials != null || (freeReading && !lockedReading))) {
            NineKeyCandidateRules.confirmedInitials(lexicon, buffer)?.takeIf { word ->
                !HiddenCandidates.isHidden(word) && word != literalLabel && word !in hiddenWords() &&
                    allSegmentChips.none { it.word == word } && added.none { it.word == word } &&
                    (pickedInitials == null || commonIndex.initialsOf(word, buffer) == pickedInitials)
            }
        } else null
        val reserved = if (verified == null) corrected else
            NineKeyWholeWord.reserveInitials(corrected, verified, pickedInitials != null)
        val rankedPeers = if (freeReading && unclaimed && !focusedTail && carried == null &&
            (move == null || common.prefixOnly(reserved.firstOrNull())) &&
            exactChars.isEmpty() &&
            NineKeySyllableEditor.activeIndex < 0) {
            val whole = common.completePrefix(reserved) { word -> allSegmentChips.any { it.word == word } }
            if (buffer.length in 4..6 && !common.contextual && whole.firstOrNull() in common.exact &&
                whole.first().length == 2 && lexicon != null && move == null) {
                NineKeyWholeWord.keepPeers(whole, peers) { word -> allSegmentChips.any { it.word == word } }
            } else whole
        } else reserved
        // A repeated generic selection should not mask an explicit collocation.
        // Apply this after learned moves but never over a pin, shortcut or manual reading.
        val peer = if (buffer.length in 4..6 && freeReading && available && shortcuts.isEmpty() &&
            learnedShortcuts.isEmpty() && !focusedTail && carried == null && exactChars.isEmpty() &&
            NineKeySyllableEditor.activeIndex < 0 && lexicon != null && contextScoringOn &&
            !lastCommittedWord.isNullOrBlank() && currentLearningSession() != null &&
            rankedPeers.firstOrNull()?.length == 2) {
            NineKeyWholeWord.contextualPeer(buffer, lastCommittedWord, rankedPeers, peers, spellings) { word ->
                allSegmentChips.any { it.word == word } || added.any { it.word == word }
            }
        } else null
        val contextual = if (peer == null) rankedPeers else listOf(peer.first) + (rankedPeers - peer.first)
        val slots = if (freeReading && available && !lockedReading && !focusedTail && carried == null &&
            shortcuts.isEmpty() && NineKeySyllableEditor.activeIndex < 0 && currentLearningSession() != null)
            UserCandidateRanker.get(context).selectionSlots(buffer) {
                it in contextual || it in assembledWords
            } else null
        val orderedPublished = (slots?.order(contextual, assembledWords) ?: contextual).ifEmpty {
            // Final filtering may remove all words after the initial fallback decision.
            if (buffer.isEmpty()) emptyList() else {
                val raw = literalText ?: literalCandidate(buffer)
                val label = LITERAL_CANDIDATE_PREFIX + raw
                NineKeyLocalCandidates.setLiteralFallback(raw, label)
                NineKeyLocalCandidates.setPlaceholder(null)
                listOf(label)
            }
        }
        val peerReading = peer?.takeIf { it.first == orderedPublished.firstOrNull() }?.second
        // Correct the hint after final ranking without changing native commit spans.
        val compact = if ((selectedKey == null || selectedMixed.isNotEmpty()) && overrideText == null && pickedSegmentation == null &&
            shortcuts.isEmpty() && buffer.length >= 2) {
            orderedPublished.firstOrNull()?.let { word ->
                peerReading ?: carried?.takeIf { it.word == word }?.spelling ?: commonIndex.previewSpelling(word, buffer)
            }
        } else null
        NineKeyLocalCandidates.setSegmentationPreview(
            compact ?: preview?.takeIf { it == directory || it == firstCandidateReading }
        )
        NineKeyLocalCandidates.setPreedit(compact ?: preview)
        // A full reading verified against this run can lead the column even after beam pruning.
        val automaticSplit = NineKeyPreviewText.exactSegmentation(buffer, peerReading ?: firstCandidateReading)?.let { exact ->
            segmentations.firstOrNull { it.syllables == exact.syllables } ?: exact.also {
                segmentations = segmentations + it
            }
        }
        val activeSplit = pickedSeg ?: automaticSplit
        fun showVerifiedHints() {
            val rows = commonIndex.sideHints(buffer, hiddenWords()).values.distinct().take(3).map { NineKeySideSegmentation(it, 0, it, 0) }
            if (rows.isEmpty()) sideColumn.showEmpty()
            else sideColumn.showInitialsHints(rows, currentSentence = orderedPublished.firstOrNull())
        }
        if (pickedInitials != null && pickedSeg == null && pickedReading == null &&
            session.initialChoices.any { it.initials == pickedInitials }) {
            displayedSegmentations = emptyList()
            selectedSegmentation = 0
            sideColumn.showInitialsHints(session.initialChoices, selectedInitials = pickedInitials)
        } else if (continuationHint != null && pickedSeg == null && pickedReading == null &&
            session.continuation?.word in orderedPublished && (pickedInitials == null || pickedInitials == continuationHint)) {
            displayedSegmentations = emptyList()
            selectedSegmentation = 0
            val hints = (listOf(continuationHint) + orderedPublished.take(12)
                .mapNotNull { commonIndex.initialsOf(it, buffer) }).distinct().take(3)
            sideColumn.showInitialsHints(hints.map { NineKeySideSegmentation(it, 0, it, 0) },
                currentSentence = orderedPublished.firstOrNull())
        } else if (buffer.length == 1) {
            displayedSegmentations = emptyList()
            selectedSegmentation = 0
            sideColumn.showLetters(buffer[0])
        } else if (segmentations.isEmpty()) {
            displayedSegmentations = emptyList()
            selectedSegmentation = 0
            if (buffer.isEmpty()) sideColumn.showIdle() else {
                // Only real data may reach the column: a DP split, or the initials of words that
                // actually came back. Guessed letter runs (`xqqrqqq` for `97`) are never shown.
                // A guessed initials run is not information the user can act on;
                // keep the column empty instead of echoing synthesised letters.
                showVerifiedHints()
            }
        } else {
            if (selectedSegmentation > segmentations.lastIndex) selectedSegmentation = 0
            // 用户反馈 ②：整串都按在同一个键上（999 = www）时，DP 猜出来的读音（xxx / zzz）
            // 和用户手指按的东西对不上，左栏应该先给字面字母本身；候选条里的叠词（呜呜呜）
            // 也挂在同一串上（见 localCandidates 的「重复音节」补池）。这一行是 HINTS 模式，
            // 点一下仍然走简拼查询，不冒充候选。
            val literalRun = NineKeyLiteralLetters.repeatedRun(buffer)
            if (literalRun != null && literalRun.length >= MIN_REPEATED_RUN_DIGITS) {
                displayedSegmentations = emptyList()
                selectedSegmentation = 0
                sideColumn.showInitialsHints(
                    listOf(
                        NineKeySideSegmentation(
                            text = literalRun,
                            rawIndex = 0,
                            initials = literalRun,
                            candidateCount = countCandidatesForInitials(literalRun),
                        ),
                    ),
                    currentSentence = finalCandidates.firstOrNull(),
                )
            } else if (mixedFallback && automaticSplit == null && pickedSeg == null) {
                displayedSegmentations = emptyList()
                // #1/#2: `249` has no syllable split; show the initials of the words it actually
                // produced (`bhy`/`bhw`/`agz`) instead of echoing the digits. Only when no word
                // has a pinyin do we fall back to the previous compact representation.
                // 左栏「无显示」：97（xs）这类整串没有合法音节切分的输入，以前这里是空白列。
                // 用户看到的是「左栏什么都没有」，而这恰好是输入缩写的那一刻，最需要有个东西
                // 说明「现在打的是 xs」。这里把整串的首字母作为可点的提示行显示，仍然不冒充
                // 候选（它是 HINTS 模式，点一下走简拼查询）。
                // 用户要的顺序：上面一行是「按下的键」本身，下面一行才是 DP 按字典推出的读音。
                // 九键把 xs / zp / wq 都按成 97，字面字母只能靠固定白名单还原（xs = 97），
                // 不在白名单里就没有可信的字面答案，只显示读音行。
                val literal = NineKeyLiteralLetters.lettersFor(buffer)
                val reading = mixedLetters(segmentations)?.takeIf { it.isNotBlank() }
                val hintRows = NineKeyInitialsHint.mixedRows(buffer, literal, reading, initialsHints)
                    .map { NineKeySideSegmentation(it, 0, it, 0) }
                if (hintRows.any { NineKeySideColumnPolicy.accepts(it.text, finalCandidates.firstOrNull()) }) {
                    sideColumn.showInitialsHints(
                        hintRows,
                        currentSentence = finalCandidates.firstOrNull(),
                    )
                } else {
                    showVerifiedHints()
                }
            } else {
                // #2: the 48 dp column clips after ~2 syllables, so DP rows that only differ at
                // the tail (`bu zhi dan` / `bu zhi dao` / `bu zhi dang`) would render as three
                // identical `bu zhi` rows. Show one row per visible prefix instead.
                // #4: `4343` splits as ge ge / ge he / he ge / he he (43 covers both ge and he),
                // so the DP's frequency order puts a g-reading first even when the words the run
                // produced (呵呵) read `he he`. Keep only rows whose first syllable matches the
                // winning candidate's reading; fall back to the full list when nothing matches
                // (e.g. the top word is a mixed-run shorthand with no syllable split).
                val display = NineKeySegmenter.distinctForDisplay(
                    if (activeSplit == null) displayOrder else listOf(activeSplit) + displayOrder
                )
                val firstSyllable = finalCandidates.firstOrNull()
                    ?.let { readingOf(it) }
                    ?.takeIf { it.isNotBlank() }
                // While a row is explicitly picked, keep every row visible so switching
                // between du/fu stays possible; the highlight (not order) shows the choice.
                val consistent = if (activeSplit != null || firstSyllable == null) {
                    emptyList()
                } else {
                    display.filter { it.syllables.firstOrNull() == firstSyllable }
                }
                val candidatesForRows = if (consistent.isEmpty()) display else consistent
                // A: an explicit lock seeds the first selection for this code; once the user
                // swipes/selects a different row, pickedSegmentation keeps that choice.
                if (pickedSegmentation == null) {
                    val locked = NineKeySegmentationPrefs.initialsFor(context, buffer)
                    val lockedIndex = segmentations.indexOfFirst { it.initials == locked }
                    if (lockedIndex >= 0) selectedSegmentation = lockedIndex
                }
                // E: candidate count desc, then shorter readings first; selected always first.
                val selectedSeg = activeSplit ?: segmentations.getOrNull(selectedSegmentation)
                // P：>8 位的长串，每一行都要「查候选数 + 读锁定偏好」，而这一列在连打时根本
                // 来不及看。只保留首行，其余行留到展开窗（候选内容与顺序都不受影响）。
                val (rowsForColumn, sideRows) = NineKeyPerf.timedMicros("publish.side") {
                    val rows = if (buffer.length > SIDE_COLUMN_ROW_DIGITS) {
                        candidatesForRows.take(1)
                    } else {
                        val sortedRows = candidatesForRows.sortedWith(
                            compareByDescending<NineKeySegmenter.Segmentation> {
                                countCandidatesForInitials(it.initials)
                            }.thenBy { seg -> seg.preedit.count { ch -> ch == ' ' } + 1 }
                        )
                        val selectedRow = sortedRows.firstOrNull { it == selectedSeg }
                        if (selectedRow == null) {
                            sortedRows
                        } else {
                            buildList(sortedRows.size) {
                                add(selectedRow)
                                sortedRows.forEach { if (it != selectedRow) add(it) }
                            }
                        }
                    }
                    rows to rows.map { seg ->
                        NineKeySideSegmentation(
                            text = seg.preedit,
                            rawIndex = segmentations.indexOf(seg),
                            initials = seg.initials,
                            candidateCount = countCandidatesForInitials(seg.initials),
                            locked = NineKeySegmentationPrefs.isLocked(context, buffer, seg.initials),
                        )
                    }
                }
                displayedSegmentations = rowsForColumn
                // 左栏「无显示」：97 这类没有合法音节切分的串，DP 仍会给出一行 z/n，但它的
                // 候选数是 0，画出来就是一条几乎空白的列。这种情况改用「简拼」提示模式，把
                // 这一串的首字母列出来，用户既看得出在打什么，也能点。
                // 实锤 2：输入态左栏只给**音节**的同键位候选（gao/gan/hao/han…），不是整串
                // 变体；用户反馈 ⑤：有音节高亮时给「被选中音节」的候选，没有高亮才给末音节。
                val previewPreedit = preview?.takeIf {
                    it.all { ch -> ch in 'a'..'z' || ch == ' ' } && t9Digits(it.replace(" ", "")) == buffer
                } ?: selectedSeg?.preedit?.trimEnd() ?: NineKeyLocalCandidates.preview().orEmpty()
                val syllableCodes = syllableCodesOf(previewPreedit, buffer)
                NineKeySyllableEditor.clampTo(syllableCodes.size)
                val editingIndex = NineKeySyllableEditor.activeIndex
                val editingCode = syllableCodes.getOrNull(editingIndex)
                val lastSyllableCode = syllableCodes.lastOrNull().orEmpty()
                val targetCode = editingCode ?: lastSyllableCode
                val syllableCandidates = NineKeyLastSyllableCandidates.forDigits(targetCode)
                if (syllableCandidates.isNotEmpty()) {
                    Timber.d(
                        "ninekey side candidates digits=%s list=%s editing=%d",
                        targetCode, syllableCandidates, editingIndex
                    )
                    val targetIndex = if (editingCode != null) editingIndex else syllableCodes.lastIndex
                    val parts = previewPreedit.trim().split(' ').filter(String::isNotEmpty)
                    bindSideReadings(buffer, parts, targetIndex, syllableCandidates, parts.getOrNull(targetIndex))
                } else if (sideRows.isNotEmpty() && sideRows.all { it.candidateCount <= 0 }) {
                    sideColumn.showInitialsHints(
                        sideRows,
                        currentSentence = finalCandidates.firstOrNull(),
                        selectableSegmentations = true,
                    )
                } else {
                    sideColumn.showSegmentations(
                        sideRows,
                        0,
                        buffer.length,
                        longestCandidateCode(finalCandidates),
                        literalHint = NineKeyLiteralLetters.lettersFor(buffer),
                    )
                }
            }
        }
        // B：这一轮算出来的全部内容打成唯一快照 —— 条、展开窗、语义上的「当前候选」都从这里取。
        // stamp 与 [publishSignature] 同源，下一轮输入一变旧池立即作废（见 publishLocalCandidates）。
        candidatePool.store(
            NineKeyCandidatePool(
                stamp = lastPublishSignature ?: publishSignature(buffer),
                words = if (orderedPublished === corrected && hits.isEmpty() && qualityOrder == null && !focusedTail && unchangedGrid && prefixes.isEmpty() && shortcuts.isEmpty() && exactChars.isEmpty() && common.words.isEmpty() && alternatives.isEmpty()) HiddenCandidates.filterWords(displayWords) else orderedPublished,
                sentences = if (narrowed || focusedTail) emptyList() else if (qualityOrder == null) dpSentences
                    else dpSentences.filter { it in orderedPublished },
                otherWords = if (narrowed || focusedTail) emptyList() else otherWords,
                emoji = if (exactChars.isEmpty()) emoji else emptyList(),
                formatChips = formatChips,
                literalLabel = literalLabel,
                segmentChips = allSegmentChips.map { it.word },
            )
        )
        NineKeyLocalCandidates.setSegmentPlan(
            chips = allSegmentChips,
            sections = plan?.sectionWords().orEmpty(),
            readings = plan?.sections?.map { it.reading }.orEmpty(),
        )
        val publishedEpoch = adaptiveEpoch
        val correctionEditor = if (added.isEmpty()) null else imeService()?.inputSessionId
        val correctionEdit = if (added.isEmpty()) null else imeService()?.directEditGeneration
        NineKeyLocalCandidates.update(orderedPublished, shortcuts) { text ->
            val correction = added.firstOrNull { it.word == text }
            if (correction == null || (publishedEpoch == adaptiveEpoch && buffer == digitBuffer &&
                    correctionEditor != null && correctionEditor == imeService()?.inputSessionId &&
                    correctionEdit == imeService()?.directEditGeneration &&
                    adaptivePolicy == CorrectionPolicy.read(context, true) && !HiddenCandidates.isHidden(text))) {
                commitLocalCandidate(buffer, text, text in shortcutWords || correction != null, correction)
            }
        }
        if (fixtureActionNs != 0L && orderedPublished.isNotEmpty()) {
            noteFixtureCandidateFrame(fixtureActionNs)
        }
        NineKeyPerf.markCandidates()
        // 真机验收：debug 构建里每 32 次发布打一轮 P95 小结，`adb logcat -s NineKeyPerf` 可取。
        NineKeyPerf.notePublish()
        // The strip only fits a handful of chips; the expanded grid is where the user asks for
        // more. Collecting the deep prefix matches costs two table scans, so it is debounced until
        // the user pauses; the expanded window still shows the strip page in the meantime.
        expandedRecall.cancel()
        NineKeyLocalCandidates.setExpandedExtra(if (narrowed || focusedTail) emptyList() else otherWords)
        if (!narrowed && !focusedTail) expandedRecall.scheduleDeepScan(pickedInitials, buffer, lexicon, otherWords, orderedPublished, pickedSeg?.syllables)
        // 卡顿整改：这行会把 preedit + 全部候选格式化成字符串，即使没有 logcat 也照样执行，
        // 所以只在 debuggable 构建里保留。
        if (NineKeyPerf.isDebuggable) {
            Timber.d("ninekey publish digits=%d preeditLength=%d candidates=%d", buffer.length,
                preview?.length ?: 0, finalCandidates.size)
        }
    }

    /**
     * E3：这次提交该记哪些「跳过」。
     *
     * 候选条是按排名渲染的，所以「排在所选词之前」= 用户看见过、却没有选它。只取紧邻的前
     * [MAX_SKIPS_PER_COMMIT] 个：再靠后的候选用户多半根本没扫到，记下来只是噪声。emoji、
     * 格式 chip、兜底标签不是可学习的词，按字符集（汉字/拉丁字母）过滤掉。
     */
    private fun passedOverCandidates(text: String): List<String> {
        val published = NineKeyLocalCandidates.texts()
        val index = published.indexOf(text)
        if (index <= 0) return emptyList()
        return published.asSequence()
            .take(index)
            .filter { word ->
                word != text && word.any { ch ->
                    ch in '\u4e00'..'\u9fff' || ch in 'a'..'z' || ch in 'A'..'Z'
                }
            }
            .take(MAX_SKIPS_PER_COMMIT)
            .toList()
    }

    /** Commit a local chip: remember the choice for ranking, drop the run and send the text. */
    private fun commitLocalCandidate(
        buffer: String, text: String, shortcut: Boolean = false,
        correction: AdaptiveCorrection.Hit? = null
    ) {
        // 清单 3：format chips carry their own commit text (phone keeps digits, date keeps dashes).
        val formatText = formatCommit[text]
        if (formatText != null) {
            clearLocalState("format")
            imeService()?.commitDirectText(formatText) ?: onAction(KeyAction.CommitAction(formatText))
            return
        }
        // 任务 3：兜底候选把字母串原样上屏，不走引擎候选路径。
        val literal = NineKeyLocalCandidates.literalFallbackText()
        if (literal != null && text == NineKeyLocalCandidates.literalFallbackLabel()) {
            val request = commits.request(literal, buffer, NineKeyCommitPipeline.Source.LOCAL_CHIP)
                ?: return
            val accepted = commits.dispatch(request) {
                val commitStart = System.nanoTime()
                clearLocalState("literal")
                imeService()?.commitDirectText(literal)
                    ?: onAction(KeyAction.LocalCandidateAction(literal))
                MainThreadBudget.record("ninekey-commit", System.nanoTime() - commitStart)
                lastCommittedWord = literal
            }
            if (!accepted) return
            NineKeyPerf.markCommit()
            return
        }
        // 二.9：分段候选优先——点「第 N 段」的候选只上屏这一段，剩下的数字继续留在 preedit。
        // 标签过期（串已经变长/变短）时 resolve 返回 null，落到下面的普通上屏路径；
        // 闭包捕获的 buffer 也可能已经不是当前这一轮，先比一次再解析。
        if (buffer == digitBuffer) {
            val segmentChip = NineKeyLocalCandidates.segmentChipAt(text, buffer)
            if (segmentChip != null) {
                commitSegment(buffer, text, segmentChip)
                return
            }
        }
        // #1: a chip whose label no longer exists in the current list (reorder/publish race)
        // must still put its text on screen instead of dropping the tap.
        val known = text == NineKeyLocalCandidates.placeholder() ||
            text in NineKeyLocalCandidates.expandedTexts()
        if (!known) {
            clearLocalState("stale-chip")
            imeService()?.commitDirectText(text) ?: onAction(KeyAction.CommitAction(text))
            return
        }
        // G216: one request object for every source; a rapid second tap is refused by the gate.
        val request = commits.request(text, buffer, NineKeyCommitPipeline.Source.LOCAL_CHIP) ?: return
        // #67: keep the digits the committed word did not consume, so a 4-digit run can commit a
        // 2-syllable word and keep resolving the rest instead of dropping the whole buffer.
        // 用户反馈 ①：旧实现只看「当前整串切分」，当这条切分不是用户点的那个词时会算出 0 位，
        // 于是 preedit 不变、候选条继续显示上一轮——现在先按词自己的读音算消耗。
        val consumed = if (shortcut) buffer.length else NineKeyCommitSpan.consumed(
            buffer, text, digitBuffer, pickedReading, pickedInitials, ::initialsOfWord, ::readingDigits
        ) {
            segmentations.getOrNull(selectedSegmentation)?.let {
                NineKeyCandidateRules.encodeDigits(it.syllables.joinToString(""))
            }
        }
        val remaining = buffer.drop(consumed)
        val emptied = remaining.isEmpty()
        // Only learn a spelling verified against the chosen word.
        val choice = NineKeySelection.capture(text, buffer.take(consumed))
        // clearLocalState() wipes the published preedit before the service commits; keep the
        // letters here so the commit can still swallow the engine's stale echo of them.
        NineKeyLocalCandidates.rememberCommitLetters(NineKeyLocalCandidates.preedit())
        // 清单 E3：先取「排在这个词前面、却没被选中」的快照——dispatch 里的 clearLocalState()
        // 会清空已发布的候选，进闭包之后就取不到了。
        val passedOver = passedOverCandidates(text)
        val learningSession = currentLearningSession()
        val accepted = commits.dispatch(request) {
            val commitStart = System.nanoTime()
            // 逐音节回选：这一段「数字码 + 上屏文字」记进历史，长按左列时才知道第 N 段之后
            // 要删掉哪些已上屏的字。
            rememberCommittedSection(buffer.take(consumed), text)
            // R1: commit first. The editor must receive the text before any ranking, undo or strip work.
            if (emptied) {
                clearLocalState("commit")
            } else {
                session.mirror(remaining)
                selectedSegmentation = 0
            }
            dispatchLocalCandidate(NineKeyScript.output(context, text))
            MainThreadBudget.record("ninekey-commit", System.nanoTime() - commitStart)
            if (learningSession != null && learningSession == currentLearningSession()) {
                if (correction != null) AdaptiveCorrection.learn(context, buffer, correction)
                else choice.record(context, if (emptied) passedOver else emptyList())
            }
            lastCommittedWord = text
        }
        if (!accepted) return
        NineKeyPerf.markCommit()
        // 卡顿整改：上屏改写了 usage 与学习记忆，候选记忆必须作废，否则重发的同一 buffer 会
        // 命中旧表（旧实现里这只是一次多余的重算，现在是错误结果）。
        invalidateCandidateMemo()
        // 用户反馈 ①：上屏后如果还有剩余数字，同一帧就用剩余拼音重查候选（publishLocalCandidates
        // 会重新分段/查表，不会复用上一轮的列表）；剩余为空才换成下一词预测页。
        if (!emptied) {
            publishLocalCandidates()
        }
    }

    /**
     * 二.9：上屏「某一段」的候选。
     *
     * 与普通候选上屏只差「消耗多少数字」：普通候选按词自己的读音推算，段候选直接用它记录的边界，
     * 所以 `5468426842674` 点「今天」之后 `426842674` 仍留在 preedit 里，候选条立刻换成「天气」
     * 那一段的候选（[publishLocalCandidates] 用剩余数字重算，不复用上一轮的列表）。
     */
    private fun commitSegment(
        buffer: String,
        text: String,
        chip: NineKeySegmentedCandidates.Chip,
    ) {
        val request = commits.request(text, buffer, NineKeyCommitPipeline.Source.LOCAL_CHIP)
            ?: return
        val remaining = chip.remainingDigits
        val suffix = NineKeyPrefixChoices.suffix(buffer, NineKeyLocalCandidates.preedit(), chip)
        val leader = NineKeyLocalCandidates.texts().firstOrNull()
        val continuation = if (suffix == null && leader != null && leader.startsWith(text)) {
            NineKeyPrefixChoices.continuation(buffer, leader,
                org.fcitx.fcitx5.android.input.candidates.CommonReadings.current.previewSpelling(leader, buffer), chip)
        } else null
        val emptied = remaining.isEmpty()
        // Only learn a spelling verified against the chosen word.
        val choice = NineKeySelection.capture(text, chip.consumedDigits)
        NineKeyLocalCandidates.rememberCommitLetters(NineKeyLocalCandidates.preedit())
        val learningSession = currentLearningSession()
        val accepted = commits.dispatch(request) {
            val commitStart = System.nanoTime()
            // 逐音节回选：段候选一次上屏一整段，消耗的数字就是本段数字码的余量。
            rememberCommittedSection(buffer.dropLast(remaining.length), text)
            // R1: commit first. The editor must receive the text before any ranking or strip work.
            if (emptied) {
                clearLocalState("segment-commit")
            } else {
                session.mirror(remaining)
                selectedSegmentation = 0
                pickedSegmentation = null
                pickedInitials = null
                pickedReading = null
                localSyllableOverride = suffix?.let { listOf(it) }
                session.continuation = continuation
                sideReading = null
            }
            // Re-entering onAction here clears the unconsumed run as an ordinary commit.
            if (emptied || keyActionListener == null) dispatchLocalCandidate(NineKeyScript.output(context, text))
            else super.onAction(
                KeyAction.LocalCandidateAction(NineKeyScript.output(context, text), remaining),
                KeyActionListener.Source.Keyboard
            )
            MainThreadBudget.record("ninekey-commit", System.nanoTime() - commitStart)
            if (learningSession != null && learningSession == currentLearningSession()) {
                choice.record(context)
            }
            lastCommittedWord = text
        }
        if (!accepted) return
        NineKeyPerf.markCommit()
        // 卡顿整改：同 commitLocalCandidate，学习记忆变了，候选记忆必须作废。
        invalidateCandidateMemo()
        if (!emptied) {
            // 同帧重查：剩余数字还在，候选条必须马上变成「接下来这段拼音」的候选。
            publishLocalCandidates()
        }
    }

    /** 记一段已上屏的文字；超过上限就丢最早的一段（老的已经退到屏幕外面了）。 */
    private fun rememberCommittedSection(digits: String, text: String) {
        if (text.isEmpty()) return
        if (committedSections.size >= RESELECT_MAX_SECTIONS) {
            committedSections.removeAt(0)
        }
        committedSections += NineKeySyllableReselect.Section(
            digits = if (digits.all { it in '2'..'9' }) digits else "",
            text = text,
        )
    }

    /**
     * 逐音节回选：长按左列时把「回到第 N 音节」发布成候选条。
     *
     * 为什么走候选条而不是弹窗：候选条就是用户正在看的那一排，点一格等于一次普通候选上屏，
     * 不需要额外的窗口层级（输入法窗口里开 AlertDialog 在部分机型上没有主题，直接崩）。
     *
     * 降级：会话已清空 / 没有分段计划 / 只有一段时，回选没有意义，退化成一次普通删除，
     * 绝不抛异常 —— 长按期间会话可能已经被上屏或切输入框清掉。
     */
    private fun openSyllableReselectMenu(): Boolean {
        val targets = NineKeySyllableReselect.menuTargets(committedSections)
        if (targets.isEmpty()) {
            // 正在打字（还有未上屏的数字）时长按不该删字：那会打断用户正在打的这一句。
            // 仍然返回 true 吃掉这次长按，避免按钮松手时又触发一次普通点击（打出一个标点）。
            if (!session.isEmpty) {
                Timber.d(
                    "ninekey reselect: no history while composing (%d digits), ignore long-press",
                    session.digits.length
                )
                return true
            }
            Timber.d(
                "ninekey reselect: no history (%d sections), falling back to delete",
                committedSections.size
            )
            if (imeService()?.deleteWordBeforeCursor() == true) return true
            return imeService()?.deleteSentenceBeforeCursor() == true
        }
        val labels = targets.map { NineKeySyllableReselect.label(it) }
        NineKeyLocalCandidates.update(labels) { label -> onReselectMenuPick(label) }
        return true
    }

    private fun onReselectMenuPick(label: String) {
        val target = NineKeySyllableReselect.targetOf(label)
        if (target == null) {
            // 候选条上混进了普通词：按一次普通重绘把它换回当前码的候选。
            publishLocalCandidates()
            return
        }
        reselectTo(target)
    }

    /**
     * 回到第 [target] 段：删掉它之后已上屏的文字，把这段及之后的数字码塞回 preedit 重选。
     *
     * 删除用 `deleteSurroundingTextInCodePoints`（emoji 按 1 个算），和退格分级删除走同一个
     * 编辑器路径；删完再 `publishLocalCandidates()`，候选条立刻变成第 [target] 段那一轮的候选。
     */
    private fun reselectTo(target: Int): Boolean {
        val result = NineKeySyllableReselect.reselect(committedSections, target)
        if (result.degraded) {
            Timber.d("ninekey reselect: degraded target=%d reason=%s", target, result.reason)
            return false
        }
        if (result.dropCount <= 0) return false
        val ic = imeService()?.currentInputConnection ?: return false
        // 安全闸：光标前必须真的躺着我们要删的那段文字。
        // 中间如果插过标点、英文、预测词（都不记进段表），按段表去删就会删错用户内容，
        // 宁可降级成「什么都没发生」也不删错。
        val before = runCatching { ic.getTextBeforeCursor(result.droppedText.length, 0) }
            .getOrNull()?.toString()
        if (before != result.droppedText) {
            Timber.d(
                "ninekey reselect: history mismatch, skip (expectedLength=%d beforeLength=%d)",
                result.droppedText.length,
                before?.length ?: 0
            )
            return false
        }
        val deleted = runCatching {
            // 先把引擎这边残留的 composing 关掉，再删已上屏的文字：否则删除会被当成
            // 「在 composing 里退格」，删掉的是 preedit 而不是用户要回选的那几个字。
            ic.setComposingText("", 1)
            ic.finishComposingText()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                ic.deleteSurroundingTextInCodePoints(result.dropCount, 0)
            } else {
                ic.deleteSurroundingText(result.dropCount, 0)
            }
            true
        }.onFailure { failure ->
            Timber.w(
                failure,
                "ninekey reselect: delete failed target=%d drop=%d",
                target,
                result.dropCount
            )
        }.getOrDefault(false)
        if (!deleted) return false
        PreeditLifecycle.onSelectionChanged()
        while (committedSections.size > result.keptSections) {
            committedSections.removeAt(committedSections.lastIndex)
        }
        session.mirror(result.remainingDigits)
        pickedSegmentation = null
        selectedSegmentation = 0
        selectedLetter = null
        pickedInitials = null
        pickedReading = null
        NineKeyLocalCandidates.setSegmentationPreview(null)
        // 同一帧重查：剩余数字已经回到 buffer，候选条必须立刻换成第 N 段的候选。
        publishLocalCandidates()
        Timber.d(
            "ninekey reselect: target=%d keptSegments=%d droppedSegments=%d remainingLength=%d",
            result.targetSection,
            result.keptSections,
            result.droppedSections,
            result.remainingDigits.length
        )
        return true
    }

    /** [word] 的九键数字串；词表里查不到读音时返回空串。 */
    private fun readingDigits(word: String): String {
        if (word.isEmpty()) return ""
        if (word.length == 1) {
            val single = charReadingTable?.get(word[0])
            if (!single.isNullOrBlank()) return NineKeyCandidateRules.encodeDigits(single)
        }
        val pinyin = fullPinyinOf(word) ?: return ""
        return NineKeyCandidateRules.encodeDigits(pinyin)
    }

    private fun currentLearningSession(): Long? {
        val ime = imeService() ?: return null
        if (ime.currentInputConnection == null ||
            !org.fcitx.fcitx5.android.input.PasswordFieldPolicy.allowsLearning(ime.currentInputEditorInfo)
        ) return null
        return ime.inputSessionId
    }

    private fun dispatchLocalCandidate(text: String) {
        // The expanded window still uses this keyboard's commit handler, but detaches
        // its key listener. Send the same guarded action through the IME in that case.
        if (keyActionListener == null) imeService()?.commitLocalCandidate(text)
        else onAction(KeyAction.LocalCandidateAction(text))
    }

    private fun imeService(): FcitxInputMethodService? {
        var ctx: android.content.Context? = context
        repeat(12) {
            if (ctx is FcitxInputMethodService) return ctx
            ctx = (ctx as? android.content.ContextWrapper)?.baseContext ?: return null
        }
        return null
    }

    /**
     * Drop the digit run. Every path that ends or invalidates a composition goes through here,
     * so nothing can outlive its buffer.
     */
    private fun clearLocalState(reason: String = "unknown") {
        cancelDigitPublish()
        resetAdaptive()
        prefixSession.clear()
        exactReadingEpoch++
        Timber.d("ninekey clear digits=%d reason=%s", digitBuffer.length, reason)
        pickedSegmentation = null
        isActive = false
        formatCommit.clear()
        session.clear()
        // Local T9 may never receive an empty host preedit after the last syllable.
        refreshRightColumnKey(composing = false)
        localSyllableOverride = null
        sideReading = null
        undo.clear()
        segmentations = emptyList()
        displayedSegmentations = emptyList()
        selectedSegmentation = 0
        selectedLetter = null
        pickedInitials = null
        pickedReading = null
        sideColumn.showIdle()
        NineKeyLocalCandidates.clear()
        // G76 ③：分段计划缓存也跟着整轮清空 —— 上屏/换串后旧 plan 的「剩余数字」不再对应。
        plans.invalidateSegments()
        // 卡顿整改：上屏/清空后学习记忆与隐藏表都可能变，候选记忆必须作废。
        invalidateCandidateMemo()
        // I: a cleared run must trigger a fresh input-to-candidates timer next time.
        perfInputBuffer = null
        // 用户反馈 ⑤：会话清空后不能再挂着某个音节的编辑态，否则下一次输入会错高亮。
        NineKeySyllableEditor.clear()
    }

    /**
     * 用户反馈 r19：切到 26 键时必须把九键本地会话一次性清空 —— 本地 preedit 不经过引擎，
     * 键盘类型切换不会自动收尾，条带与候选会以 26 键的壳继续显示九键内容。
     */
    internal fun clearLocalSessionOnSwitch(target: String) {
        clearLocalState("layout-switch")
        Timber.d("ninekey session cleared on layout switch -> %s", target)
    }

    /**
     * M-23：26 键切到九键时，引擎里尚未提交的拼音原串（`nihao`）按同一套 T9 规则编码回
     * 数字串，交给九键本地会话重新算候选。只重建组合，不提交、不清正文、不动光标。
     *
     * @return true 表示已接收并已发布本地候选。
     */
    internal fun adoptEngineComposition(letters: String): Boolean {
        if (!isAttachedToWindow) return false
        val digits = NineKeyCandidateRules.encodeDigits(letters)
            .take(NineKeyCandidateRules.MAX_DIGITS)
        if (digits.isEmpty()) return false
        // 用户已经在九键上输入了自己的数字串时不覆盖。
        if (digitBuffer.isNotEmpty() && digitBuffer != digits) return false
        session.replaceDigits(digits)
        selectedSegmentation = 0
        pickedSegmentation = null
        pickedInitials = null
        pickedReading = null
        isActive = true
        publishLocalCandidates()
        Timber.d(
            "ninekey adopted 26-key composition digits=%d letters=%d",
            digits.length, letters.length,
        )
        return true
    }

    /**
     * Keep the local digit run in step with the engine preedit.
     *
     * Nine-key preedit is “selected hanzi + remaining digits”. Once the selected part appears, a
     * list derived from the whole digit run no longer matches what the user can still choose
     * (the classic “pinyin and words do not correspond” report), so only the digits after the
     * last committed hanzi are kept. A pure digit run is mirrored verbatim.
     */
    override fun onPreeditUpdate(text: CharSequence) {
        // 用户反馈 ②③：九键本地音节串阶段引擎 preedit 是空的，只按引擎 text 判断会把两态
        // 一直画成「空闲」；图标两态统一由本地 digit 缓冲驱动。
        refreshRightColumnKey(composing = digitBuffer.isNotEmpty())
        if (text.isEmpty()) return
        val lastHan = text.indexOfLast { it.code in 0x4E00..0x9FFF }
        val digits = NineKeyPreeditMirror.remainingDigits(text)
        if (digits == digitBuffer) return
        // A stale engine composition must never grow the run: the user typed this buffer, and
        // adopting a longer digit string produced four-syllable words for a two-syllable input
        // ("buneng" resolving 不能自已 while 不能 was missing entirely).
        if (digits.length > digitBuffer.length) {
            Timber.w("ninekey ignore-longer-engine-run ours=%d engine=%d", digitBuffer.length, digits.length)
            return
        }
        if (digits.isEmpty()) {
            if (lastHan >= 0) clearLocalState("engine-selection")
            return
        }
        session.mirror(digits.takeLast(NineKeyCandidateRules.MAX_DIGITS))
        selectedSegmentation = 0
        pickedSegmentation = null
        pickedInitials = null
        pickedReading = null
        publishLocalCandidates()
    }

    /**
     * A keyboard can be re-attached without being detached first (layout switch, input view
     * rebuild); whatever digit run the previous attachment had must not leak into the new one.
     */
    /**
     * 右列第 2 行两态：空闲 = 表情，输入态 = 清除
     * （[R.drawable.ic_toolbar_close_24]）。图标复用主题的 Alternative/Accent 着色，不写死颜色。
     */
    private fun refreshRightColumnKey(composing: Boolean) {
        val contextKey = findViewById<ImageTextKeyView>(R.id.button_nine_context)
        contextKey?.let { view ->
            if (composing) {
                view.img.visibility = View.GONE
                view.img.imageResource = 0
                view.mainText.visibility = View.VISIBLE
                view.mainText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                view.mainText.text = context.getString(R.string.i18n_ninekey_clear)
            } else {
                view.img.visibility = View.VISIBLE
                view.mainText.visibility = View.GONE
                val size = (24 * resources.displayMetrics.density).toInt()
                if (view.img.layoutParams.width != size) {
                    view.img.layoutParams = view.img.layoutParams.apply { width = size; height = size }
                }
                view.img.imageResource = R.drawable.ic_baseline_tag_faces_24
                view.mainText.text = ""
            }
            view.updateNativeDescription(if (composing) "清除当前输入" else "表情")
        }
        // 右下角输出键：空闲=宿主编辑器动作图标、输入态 ←（蓝）。点按语义不变
        // （Return = commit preedit + performEditorAction），只切图标。
        val output = findViewById<ImageKeyView>(R.id.button_return)
        if (composing) {
            output?.img?.imageResource = if (theme.iceKeyboardPalette() != null)
                R.drawable.ic_baseline_keyboard_return_24 else R.drawable.symbol_arrow
        } else {
            // setReturnDrawable 同时恢复内容描述（下一项/完成/发送/搜索/回车）。
            output?.setReturnDrawable(returnActionDrawable)
        }
    }

    // ---------------- 用户反馈 ⑤：音节点选 / 高亮编辑态 ----------------

    /** preedit 按空格切音节，第 i 段的 digit 串 = buffer 对应偏移的等长切片。 */
    private fun syllableCodesOf(preedit: String, digits: String): List<String> {
        val parts = preedit.trim().split(' ').filter { it.isNotEmpty() }
        val codes = ArrayList<String>(parts.size)
        var offset = 0
        parts.forEach { part ->
            val end = offset + part.length
            codes.add(if (end <= digits.length) digits.substring(offset, end) else "")
            offset = end
        }
        return codes
    }

    private fun onEditingSyllableTapped(index: Int) {
        Timber.d("ninekey syllable edit select index=%d", index)
        // 左栏换成「被选中音节」的候选：强制刷新，绕过 publishLocalCandidates 的签名短路。
        publishLocalCandidates(forceSideColumn = true)
    }

    private fun bindSideReadings(
        buffer: String, parts: List<String>, index: Int, options: List<String>, selected: String?,
    ) {
        val editor = imeService()?.inputSessionId
        sideColumn.showSyllableCandidates(options, selected) { picked ->
            if (editor == null || imeService()?.inputSessionId != editor ||
                session.digits != buffer || index !in parts.indices) return@showSyllableCandidates
            val choice = NineKeySideReading(buffer, parts, index, picked)
            val original = parts[index]
            if ((picked.length < original.length || (sideReading?.remaining?.isNotEmpty() == true && choice.remaining.isNotEmpty())) &&
                choice.validFor(buffer)) {
                sideReading = choice
                pickedReading = choice.syllables.joinToString("")
                pickedSegmentation = null
                pickedInitials = null
                localSyllableOverride = null
                scheduleExactReading(choice.syllables.size)
                publishLocalCandidates(forceSideColumn = true)
            } else {
                if (!t9Digits(picked).startsWith(t9Digits(original))) return@showSyllableCandidates
                sideReading = null
                if (!localRebuildSyllable(index, picked, parts.joinToString(" "))) return@showSyllableCandidates
            }
            org.fcitx.fcitx5.android.data.InputFeedbacks.hapticFeedback(sideColumn)
        }
    }

    /** Resolve a shorter syllable against only the digits it actually covers. */
    private fun publishSideReading(selection: NineKeySideReading): Boolean {
        val buffer = selection.digits
        val code = selection.consumed
        val hidden = hiddenWords()
        val common = org.fcitx.fcitx5.android.input.candidates.CommonReadings.current
        val words = NineKeySideWords.resolve(selection, common)
        words.removeAll(hidden)
        val shortcuts = org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.current
            .matches(code, hidden, selection.syllables.joinToString(""))
        val items = org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex.insert(words.toList(), shortcuts)
        if (items.isEmpty()) return false
        val completions = if (selection.remaining.isEmpty()) emptyList() else {
            val rows = common.exactWords(buffer).mapNotNull { word ->
                common.readingOf(word, buffer)?.let { word to it }
            } + NineKeyLexicon.current()?.full?.exactEntries(buffer).orEmpty()
            selection.completions(rows, hidden)
        }
        val combined = completions + items.filterNot { it in completions }
        val chips = combined.map {
            if (it in completions) NineKeySegmentedCandidates.Chip(it, 0, buffer, "")
            else NineKeySegmentedCandidates.Chip(it, 0, code, selection.remaining)
        }
        expandedRecall.cancel()
        formatCommit.clear()
        NineKeyLocalCandidates.setLiteralFallback(null, null)
        NineKeyLocalCandidates.setPlaceholder(null)
        NineKeyLocalCandidates.setCode(buffer, selection.preview)
        NineKeyLocalCandidates.setExpandedExtra(emptyList())
        NineKeyLocalCandidates.setSegmentationPreview(null)
        NineKeyLocalCandidates.setSegmentPlan(chips, emptyList())
        NineKeyLocalCandidates.setPreedit(selection.preview)
        candidatePool.store(NineKeyCandidatePool(stamp(), combined, segmentChips = combined))
        NineKeyLocalCandidates.update(combined, shortcuts) { commitLocalCandidate(buffer, it) }
        val suffix = selection.remaining
        val suffixOptions = NineKeyLastSyllableCandidates.forDigits(suffix)
        val next = suffixOptions.firstOrNull { t9Digits(it) == suffix }
        if (next != null) {
            // Keep the locked prefix while choosing the next syllable.
            val parts = selection.syllables + next
            bindSideReadings(buffer, parts, parts.lastIndex, suffixOptions, null)
        } else {
            val options = NineKeyLastSyllableCandidates.forDigits(t9Digits(selection.parts[selection.index]))
            bindSideReadings(buffer, selection.parts, selection.index, options, selection.choice)
        }
        return true
    }

    /**
     * r11 ②：本地重建替换 —— 引擎 preedit 为空（本地预览模式）时唯一能改段的路径。
     *
     * 按音节串算出被替换音节的 digit 偏移，用 T9 映射把新音节编码回去，再让
     * [publishLocalCandidates] 用 override 串发布 preedit。只改 preedit/本地候选，
     * 不 commit、不动正文；编辑会话变了就丢弃。
     */
    private fun localRebuildSyllable(index: Int, picked: String, source: String): Boolean {
        if (picked.isEmpty() || !picked.all { it in 'a'..'z' }) return false
        val service = imeService() ?: return false
        val editSession = service.inputSessionId
        val preedit = source.trim()
        if (preedit.isEmpty() || !preedit.all { it in 'a'..'z' || it == ' ' }) return false
        val parts = preedit.split(' ').filter { it.isNotEmpty() }.toMutableList()
        if (index !in parts.indices) return false
        val digits = session.digits
        val offset = parts.take(index).sumOf { it.length }
        if (offset + parts[index].length > digits.length) return false
        val newDigits = digits.take(offset) + t9Digits(picked) + digits.drop(offset + parts[index].length)
        if (newDigits.isEmpty()) return false
        parts[index] = picked
        if (digits != newDigits) session.replaceDigits(newDigits)
        localSyllableOverride = parts.toList()
        pickedSegmentation = NineKeySegmenter.Segmentation(parts.toList(), 0.0)
        pickedReading = parts.joinToString("")
        pickedInitials = null
        selectedLetter = null
        candidatePool.invalidate()
        invalidateCandidateMemo()
        scheduleExactReading(parts.size)
        publishLocalCandidates(forceSideColumn = true)
        if (service.inputSessionId != editSession) {
            Timber.d("ninekey syllable replace discarded: session changed index=%d", index)
            localSyllableOverride = null
            return false
        }
        Timber.d("ninekey syllable replace index=%d -> %s (local rebuild)", index, picked)
        return true
    }

    /** 拼音音节 → 九键 digit 串（abc→2、def→3 … wxyz→9）。 */
    private fun t9Digits(syllable: String): String =
        if (syllable.all { it in 'a'..'z' }) NineKeyCandidateRules.encodeDigits(syllable) else ""

    /** 输入态右列第 2 行：只清当前输入（不 commit、不退出输入法、不动正文）。 */
    private fun clearPreeditOnly() {
        clearLocalState("right-column-clear")
        imeService()?.postFcitxJob {
            sendKey(KeySym(FcitxKeyMapping.FcitxKey_Escape), KeyStates.Virtual)
        }
    }

    override fun onCompositionCleared() {
        refreshRightColumnKey(composing = false)
        super.onCompositionCleared()
    }

    override fun onAttach() {
        hiddenCache = null
        // 26 键的组合打分一直在吃 LmCache 的「上一个上屏词 → 候选」提交对加成，九键此前只有
        // bigram 模型。这里把同一份缓存接进九键的上下文重排，两套键盘对同一段使用习惯给出
        // 同方向的信号（缓存未观察过时返回 0，顺序与旧版逐字节一致）。
        NineKeyRanking.installPairBonus { prev, word ->
            org.fcitx.fcitx5.android.data.lm.LmCache.cache.bonus(prev, word)
        }
        // G4/H231-H240: attach is not a session boundary when it follows the expand/collapse
        // toggle or an IME-layout switch that kept the run. Only a real boundary (new editor,
        // commit, engine selection) drops the buffer; here we restore the UI from the buffer.
        if (NineKeySessionRetention.clearsSession(
                NineKeySessionRetention.Event.WindowAttach, windowSwitchKeepsSession
            )
        ) {
            clearLocalState("attach")
            lastCommittedWord = null
        }
        val returningFromWindow = windowSwitchKeepsSession
        windowSwitchKeepsSession = false
        // I 段：attach 只安装一次；StrictMode 探针仅在 debuggable 构建生效。
        NineKeyPerf.attach(context)
        NineKeyLocalCandidates.onForgotten = { refreshLocalCandidates() }
        NineKeySyllableEditor.install({ index -> onEditingSyllableTapped(index) }, cleared = {
            // 用户反馈 ⑤：取消高亮后左栏回到「末音节候选」。
            if (isAttachedToWindow) publishLocalCandidates(forceSideColumn = true)
        })
        // P0: the initial load already started in [init]; re-register here because detach removes
        // the listener, and re-request the load in case an earlier attempt was cancelled.
        NineKeyLexicon.addReadyListener(lexiconReadyListener)
        NineKeyLexicon.prewarm(context)
        // Both persistent learning stores load on the ranker worker. Until then the existing
        // non-learning candidates remain available without blocking the input thread.
        val attachEpoch = ++learningAttachEpoch
        val sessionEpoch = learningSessionEpoch
        runCatching { UserCandidateRanker.get(context) }.getOrNull()?.preloadForNineKey {
            exactReadingMain.post {
                if (attachEpoch != learningAttachEpoch || !isAttachedToWindow) return@post
                invalidateCandidateMemo()
                candidatePool.invalidate()
                lastPublishSignature = null
                if (sessionEpoch == learningSessionEpoch && digitBuffer.isNotEmpty()) {
                    publishLocalCandidates()
                }
            }
        }
        // 二.1: 开关读一次 + 后台加载上下文打分器；关掉时这里什么都不做。
        contextScoringOn = readContextScoringPref()
        warmContextScorer()
        super.onAttach()
        if (digitBuffer.isNotEmpty()) isActive = true
        // G239: a detach (expanded window / window switch) kept the run; republish so the left
        // column and the strip come back without waiting for the next key.
        if (digitBuffer.isNotEmpty()) publishLocalCandidates()
        // L3: closing the expanded window returns focus to the split column when a run is live.
        if (returningFromWindow && digitBuffer.isNotEmpty()) {
            post { if (isAttachedToWindow) sideColumn.requestFocusForSegments() }
        }
    }

    override fun onDetach() {
        // Expanded candidates retain their published commit handler.
        if (adaptiveHits.isEmpty() && adaptiveCode.isNotEmpty()) {
            resetAdaptive()
            lastPublishSignature = null
        }
        prefixSession.clear()
        learningAttachEpoch++
        NineKeyLexicon.removeReadyListener(lexiconReadyListener)
        // 卡顿整改：展开窗就是在这里打开的，把被去抖掉的深前缀预取同步补一次。这条路径一次
        // 会话只走几次（不是连打热路径），换来的是下拉一打开就有深度候选。
        expandedRecall.flush()
        // G5/H238-H240: detach is a *view* boundary, never a session boundary. The expanded
        // candidate window detaches this keyboard on every open, and collapsing it attaches a
        // new view. Keep the run, the committed context and the pipeline undo stack so attach
        // can restore the left column + strip; onInputSessionStarted/commit/engine selection are
        // the only clear points. This holds even when the digit run is already empty but the
        // prediction page is showing after a commit.
        windowSwitchKeepsSession = true
        NineKeyLocalCandidates.onForgotten = null
        NineKeySyllableEditor.uninstall()
        // r11 ②：本地重建的 override 串跨会话不能留，卸下键盘即作废。
        localSyllableOverride = null
        resetContextScoring()
        super.onDetach()
    }

    override fun onDetachedFromWindow() {
        cancelDigitPublish()
        learningAttachEpoch++
        NineKeyLexicon.removeReadyListener(lexiconReadyListener)
        // 视图真的销毁时丢掉还没跑的深前缀预取（[onDetach] 已经 flush 过一份）。
        expandedRecall.cancel()
        // Same reason as [onDetach]: the expanded window detaches this view, so the run and its
        // published candidates must survive until a real boundary drops them.
        windowSwitchKeepsSession = true
        resetContextScoring()
        super.onDetachedFromWindow()
    }

    /**
     * A new editor is a hard boundary. The engine briefly reports an empty preedit right after
     * a digit (before the next preedit update), so [onCompositionCleared] must not drop the
     * digit run: that is the moment the user is about to pick a word from the strip.
     */
    override fun onInputSessionStarted() {
        learningSessionEpoch++
        // G4/H232/H247: new editor is the only hard session boundary. Drop buffer + undo stack
        // here; detach/attach and expand/collapse must not reach this path.
        clearLocalState("new-session")
        // 新编辑器是硬边界：回选历史属于上一个输入框，光标前不再是被记下的那些字。
        committedSections.clear()
        lastCommittedWord = null
        super.onInputSessionStarted()
    }

    override fun onInputMethodUpdate(ime: InputMethodEntry) {
        // G5/H233: switching the input method (pinyin/English/handwriting) is a layout switch,
        // not a new editor. [onAttach] keeps the nine-key run when the switch returns to the same
        // view; a switch that creates a new attachment clears it there (documented in
        // docs/development-v058/ninekey-session-state.md).
        refreshKeyLabels()
    }

    private fun refreshKeyLabels() {
        findViewById<TextKeyView>(R.id.button_space)?.mainText?.text = "拼音"
        updateBottomMarks()
    }

    private fun updateBottomMarks() {
        keyRows.lastOrNull()?.allViews?.filterIsInstance<TextKeyView>()?.forEach { view ->
            val mark = (view.def as? KeyDef.Appearance.Text)?.displayText
            if (mark == "," || mark == ".") {
                view.mainText.text = if (mark == ",") "，" else "。"
            }
        }
    }

    override fun onPunctuationUpdate(mapping: Map<String, String>) {
        allViews.filterIsInstance<TextKeyView>().forEach { key ->
            val label = (key.def as KeyDef.Appearance.Text).displayText
            if (label.isNotEmpty() && !label.first().isLetter() && !label.first().isWhitespace())
                key.mainText.text = mapping.getOrDefault(label, label)
        }
        updateBottomMarks()
    }

    override fun onReturnDrawableUpdate(returnDrawable: Int) {
        // 用户反馈 ③：输入态输出键固定蓝←，宿主/引擎回传的搜索图标不能把它盖回去。
        if (digitBuffer.isNotEmpty() ||
            imeService()?.appliedHostComposition().isNullOrEmpty() == false
        ) {
            Timber.d("ninekey return drawable kept for composing, ignored=%d", returnDrawable)
            return
        }
        // M-24：仅在空闲态记住宿主动作（搜索/下一项/完成/发送/回车）；输入态忽略，
        // 防止 preedit 非空时宿主下发的默认回车图标覆盖掉动作身份。
        returnActionDrawable = returnDrawable
        findViewById<ImageKeyView>(R.id.button_return).setReturnDrawable(returnDrawable)
    }
}

/** Keep correction identity separate from segment and native commit spans. */
internal object NineKeyCorrections {
    fun merge(
        code: String, original: List<String>, hits: List<AdaptiveCorrection.Hit>,
        blocked: (String) -> Boolean, protected: (String) -> Boolean
    ): Pair<List<String>, List<AdaptiveCorrection.Hit>> {
        if (hits.isEmpty()) return original to emptyList()
        val eligible = hits.distinctBy { it.word }.filterNot {
            blocked(it.word) || (it.word in original && (!it.strong || it.word.length < 4))
        }
        val lead = eligible.firstOrNull() ?: return original to emptyList()
        val slot = when {
            !lead.strong -> 3
            code.length < 7 || original.firstOrNull()?.let(protected) == true -> 1
            else -> 0
        }
        val words = original.toMutableList()
        val added = mutableListOf<AdaptiveCorrection.Hit>()
        val old = words.indexOf(lead.word)
        if (old < 0) {
            words.add(slot.coerceAtMost(words.size), lead.word)
            added.add(lead)
        } else if (old > slot && lead.strong && !protected(lead.word)) {
            // A phrase recalled by the native page keeps its original commit span.
            words.add(slot, words.removeAt(old))
        }
        for (other in eligible.drop(1)) {
            if (other.word in words) continue
            words.add(5.coerceAtMost(words.size), other.word)
            added.add(other)
            break
        }
        return words to added
    }
}
