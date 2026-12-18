/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

/**
 * G26「横屏 / 分屏适配」的键盘密度档位。
 *
 * 一个 [Density] 只回答「在给定的可用高度下键盘应该长什么样」，不持有任何 Android 状态，
 * 也不自己测量。调用方把宿主窗口可分配高度（已扣除候选条高度）和当前是否横屏传进来，
 * 由 [KeyboardDensityPolicy.density] 返回该高度档的档位值；把档位落成像素是布局层的事。
 *
 * 纯 Kotlin（不依赖 `android.*`），因此单测可以在 JVM 上直接跑。
 *
 * @property keyVerticalPaddingDp 键帽上下内边距
 * @property keyGapDp 键与键之间的间隙
 * @property candidateStripMinHeightDp 候选条的最小高度，布局层不得低于该值
 * @property hideNumberRow 是否隐藏数字行（布局层没有数字行时此位无效果）
 * @property compactToolbar 是否使用紧凑工具栏
 */
data class Density(
    val keyVerticalPaddingDp: Float,
    val keyGapDp: Float,
    val candidateStripMinHeightDp: Float,
    val hideNumberRow: Boolean,
    val compactToolbar: Boolean,
)

/**
 * 按「可用高度 + 是否横屏」选择 [Density] 的策略内核。
 *
 * 高度分界是**可用高度**（窗口可分配给键盘的高度，不是屏幕高度，也不是键盘自身高度）：
 *
 * - `>= 320dp`：常规（[REGULAR]）。4 行 26 键每行仍能拿到 >= 48dp，触控目标不受影响。
 * - `220dp..320dp`：紧凑（[COMPACT]），键帽内边距和间隙收窄、候选条压到 40dp，并隐藏数字行。
 * - `< 220dp`：极紧凑（[TIGHT]），进一步收窄并启用紧凑工具栏。
 *
 * 320dp 的来源：本机 vivo 竖屏 2640px / 2.75 = 960dp，键盘按 [KeyboardHeightPolicy]
 * 取屏宽 47% 后仍会占用 200dp 以上的宿主高度；扣除候选条、preedit 与手势区后，
 * 320dp 是「4 行 26 键 + 候选条」还能保证每行约 48dp 的经验临界点
 * （4 × 48dp + 3 × 6dp 间隙 + 2 × 8dp 内边距 ≈ 242dp，再给底部手势区和 preedit 留 ~78dp）。
 * 220dp 则直接沿用 [org.fcitx.fcitx5.android.input.adaptive.KeyboardViewportSizing] 里
 * 已存在的 `tiny` 判定边界，避免项目里出现两套互相打架的「窗口太矮」阈值。
 *
 * 横屏/分屏时在同高度档上再降一档：横屏的可用高度通常只有竖屏的 ~41%（960dp → 393dp），
 * 而宽度反而更宽，键帽可以更薄；但极紧凑已是最低档，不再继续降。
 */
object KeyboardDensityPolicy {

    /** 常规档的可用高度下限。低于该值进入紧凑档。 */
    const val REGULAR_MIN_HEIGHT_DP = 320f

    /** 紧凑档的可用高度下限。低于该值进入极紧凑档。 */
    const val COMPACT_MIN_HEIGHT_DP = 220f

    /**
     * 可用宽度低于该值时，无论高度多少都退回极紧凑档。
     *
     * 26 键一行在 200dp 以下时每个键不足 ~7dp，已经不可能正常点击；这种窗口（分屏被拖到
     * 极窄、折叠屏外屏等）按最紧凑的档位渲染，至少保证还能用。
     */
    const val MIN_USABLE_WIDTH_DP = 200f

    /** 常规档：高度充裕时的默认密度。 */
    val REGULAR = Density(
        keyVerticalPaddingDp = 8f,
        keyGapDp = 6f,
        candidateStripMinHeightDp = 44f,
        hideNumberRow = false,
        compactToolbar = false,
    )

    /** 紧凑档：分屏或偏矮的窗口，隐藏数字行以换出垂直空间。 */
    val COMPACT = Density(
        keyVerticalPaddingDp = 6f,
        keyGapDp = 4f,
        candidateStripMinHeightDp = 40f,
        hideNumberRow = true,
        compactToolbar = false,
    )

    /** 极紧凑档：横屏或极矮的分屏窗口。 */
    val TIGHT = Density(
        keyVerticalPaddingDp = 4f,
        keyGapDp = 3f,
        candidateStripMinHeightDp = 36f,
        hideNumberRow = true,
        compactToolbar = true,
    )

    /**
     * 选择 [availableHeightDp] 高度、[availableWidthDp] 宽度、[isLandscape] 方向下的密度档。
     *
     * @param availableHeightDp 宿主窗口可分配给键盘的高度（dp），应已扣除候选条高度
     * @param availableWidthDp 宿主窗口可分配给键盘的宽度（dp）
     * @param isLandscape 当前是否横屏（由 `Configuration.ORIENTATION_LANDSCAPE` 得来）
     *
     * 非法输入不会抛异常：NaN 高度视为 0（极紧凑），`+Inf` 视为常规，非正宽度不触发窄窗回退。
     */
    fun density(
        availableHeightDp: Float,
        availableWidthDp: Float,
        isLandscape: Boolean,
    ): Density {
        val height = if (availableHeightDp.isNaN()) 0f else availableHeightDp
        val width = if (availableWidthDp.isNaN()) 0f else availableWidthDp

        // 窄窗优先级最高：宽度都不够一行 26 键时，高度再大也只能用最紧凑档。
        if (width > 0f && width < MIN_USABLE_WIDTH_DP) return TIGHT

        val base = tierFor(height)
        val tier = if (isLandscape) base.lower() else base
        return when (tier) {
            Tier.REGULAR -> REGULAR
            Tier.COMPACT -> COMPACT
            Tier.TIGHT -> TIGHT
        }
    }

    private fun tierFor(heightDp: Float): Tier = when {
        heightDp >= REGULAR_MIN_HEIGHT_DP -> Tier.REGULAR
        heightDp >= COMPACT_MIN_HEIGHT_DP -> Tier.COMPACT
        else -> Tier.TIGHT
    }

    private enum class Tier {
        REGULAR,
        COMPACT,
        TIGHT;

        /** 横屏降档，且不得低于 [TIGHT]。 */
        fun lower(): Tier = when (this) {
            REGULAR -> COMPACT
            COMPACT -> TIGHT
            TIGHT -> TIGHT
        }
    }

    /**
     * 键面文字缩放系数。
     *
     * REGULAR 返回 `1f`，也就是完全沿用主题里给的字号——正常全屏键盘的观感与历史版本一致；
     * 只有可用高度被压缩时才把字面收小，避免短键位里长标签（`?123`、`Space`、AltText）
     * 被 `AutoScaleTextView` 压得过扁。
     */
    fun keyLabelScale(density: Density): Float = when (density) {
        REGULAR -> 1f
        COMPACT -> 0.92f
        TIGHT -> 0.85f
        // Density 是开放的数据类，未知档位一律按「不改动」处理
        else -> 1f
    }

    /**
     * 压缩档允许键行纵向重叠的 dp 值，用来把被压扁的键盘还给按键本身。
     *
     * 键行的外观留白来自主题（`KeyView.vMargin`），布局层本身没有内边距可减，所以压缩时
     * 让相邻行最多重叠 1dp / 2dp：`vMargin` 的留白吸收了这点重叠，视觉上看不出，触控高度
     * 却是实打实多出来的。REGULAR 返回 `0f`，即正常全屏不改变任何布局。
     */
    fun rowOverlapDp(density: Density): Float = when (density) {
        REGULAR -> 0f
        COMPACT -> 1f
        TIGHT -> 2f
        else -> 0f
    }

    /**
     * 把基准键高按密度档缩放成实际键高（px）。
     *
     * `basePx <= 0`（尚未测量）返回 `0`，调用方据此跳过本帧；缩放结果至少 1px，避免返回 0
     * 让 `ConstraintLayout` 把整行折叠成一条线。REGULAR 原样返回基准值。
     */
    fun scaledKeyHeight(basePx: Int, density: Density): Int {
        if (basePx <= 0) return 0
        val numerator = when (density) {
            REGULAR -> 100L
            COMPACT -> 94L
            TIGHT -> 88L
            else -> 100L
        }
        val scaled = (basePx.toLong() * numerator + 50L) / 100L
        return scaled.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    }
}

// G26-接线
//
// 本轮（与 commit 一致）只交付内核 + 单测，**没有**接线。原因按优先级排列：
//
// 1. `InputView.resolveKeyboardSize()`（app/src/main/java/org/fcitx/fcitx5/android/input/InputView.kt:225）
//    是「决定键盘尺寸」的位置，但它拿到的 `height` 是 IME 自身测量出的内容高度（约等于键盘
//    高度本身），不是宿主可分配高度。把 `density()` 的返回值再用它去算，会在每次
//    `updateKeyboardSize()` 里把键盘越缩越小（棘轮），因此不能在这里接。
// 2. 布局层目前没有可调的键帽内边距 / 间隙：`BaseKeyboard` 的键行是上下链式约束，
//    `KeyView` 的外观由主题 drawable 决定，`TextKeyboard` 与 `NineKeySentenceKeyboard`
//    都没有「数字行」这一行可隐藏。
// 3. 候选条是固定 48dp（`KawaiiBarComponent.HEIGHT = DesignTokens.Size.touchTarget`，
//    48dp），条内的 ToolButton 与展开按钮也是 `dp(48)`。接 `candidateStripMinHeightDp`
//    只能把 48dp 压到 44/40/36，会裁掉触摸目标；作为「最小高度」接上去则是 no-op。
// 4. 唯一的数字行是密码输入时候选条里的 `IdleUi.State.NumberRow`
//    （`KawaiiBarComponent.evalIdleUiState()`，app/src/main/java/org/fcitx/fcitx5/android/input/bar/KawaiiBarComponent.kt:214），
//    隐藏它既不省高度，又会让密码输入少一条数字快捷键。
//
// 将来接线的推荐顺序：
// - 接入点 A（候选条最小高度）：`InputView.updateKeyboardSize()` 里算 `toolbarHeight`
//   的地方（约 InputView.kt:907）与 `InputView.updateStripPlacement()` 的 `stripBand`
//   （InputView.kt:602）必须共用同一个字段；接入前需要先让候选条内部控件不再写死 48dp。
// - 接入点 B（隐藏数字行）：等布局层真的引入数字行（例如给 `TextKeyboard.Layout`
//   加可选的第 5 行）后，再把 `density.hideNumberRow` 传给布局解析。
// - 接入点 C（真实可用高度）：从 `KeyboardWindow`/`InputView` 的宿主窗口边界取高度，
//   或由 `KeyboardViewportSizing` 额外返回「可分配高度」，而不是复用 `height` 字段。
