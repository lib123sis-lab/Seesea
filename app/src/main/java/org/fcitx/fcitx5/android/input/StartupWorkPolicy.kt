/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input

/**
 * 冷启动首帧（清单项 G61）的工作编排策略。
 *
 * 背景：`onStartInputView` → 第一帧可打字，真机基线 **~85ms**，目标是 **≤40ms**。
 * 这条主线程路径上混着两类工作：
 *
 * 1. **决定第一帧长什么样的**：建视图（`ensureLiveInputView` → `InputView` 整棵膨胀）、
 *    算窗口尺寸、把编辑器的 [android.view.inputmethod.EditorInfo] 交给键盘、按当前主题
 *    样式构造调色板、画导航条。这些必须在首帧之前完成，挪走只会让第一帧是错的。
 * 2. **首帧之后才生效的**：系统音效/触感开关的同步（`InputFeedbacks.syncSystemPrefs`）
 *    ——它只影响「按键时有没有声音/振动」，而按键必然晚于第一帧。
 *
 * 本类只回答「某个任务能不能放到 `view.post {}` 之后」，不做任何 Android 调用，因此
 * 可以纯 JVM 单测。接线在 [FcitxInputMethodService.onWindowShown] 与
 * [FcitxInputMethodService.onStartInputView]。
 *
 * ## 收益估算（真机 ~85ms 基线）
 *
 * - 可延后任务实测只有 **1–3ms**（`feedback.syncSystemPrefs` 是两次 `Settings.System`
 *   读取 + 一次 `ContentObserver` 注册，第二次起 observer 已注册，只剩两次读取）。
 * - 也就是说，**「把同步挪到首帧之后」最多省掉个位数毫秒，85ms → 40ms 靠它到不了**。
 * - 真正的头部在视图膨胀（26 键/九键整棵 `InputView` + `CandidatesView`），要达到 40ms
 *   必须改架构（异步膨胀 / 预创建视图池 / 首帧只画骨架），见 [Verdict] 与
 *   `FcitxInputMethodService.deferAfterFirstFrame` 的注释。
 *
 * ## 风险
 *
 * - [Task.FEEDBACK_SYSTEM_PREFS] 延后到 `post`：若系统音效/触感开关刚被改过、且用户在
 *   第一帧绘制完成前就按键，理论上会用旧值。按键必须等第一帧绘制完成，所以实际窗口为 0；
 *   退一步说，最坏结果是一次按键没有音效，不是功能错误。
 * - [Task.THEME_SYSTEM_STATE] **不延后**：`refreshSystemState()` 决定 `activeTheme`，而
 *   `InputView` 的调色板、背景图、候选条样式都在构造时绑定。挪到首帧后会让第一帧用旧主题
 *   再触发 `replaceInputViews`——等于把「重建整棵视图」从首帧前搬到首帧后，用户会看到一次
 *   闪烁，且总 CPU 更贵。它本身在系统状态未变时已经短路（`lastSystemState`），首帧代价 ≈ 0。
 */
object StartupWorkPolicy {

    /** 首帧目标（G61）：`onStartInputView` → 第一帧可打字。 */
    const val TARGET_FIRST_FRAME_MS = 40L

    /** 单个阶段的观测预算；`UiTiming.measure` 只在超预算时打日志。 */
    const val SEGMENT_BUDGET_MS = 16L

    /**
     * 首帧路径上的一个工作单元。[id] 用于日志名 `ime.startup.<id>` / `ime.startup.deferred.<id>`，
     * 是观测契约的一部分，不要随手改。
     */
    enum class Task(val id: String) {
        /** 建/复用 `InputView`（冷启动时是整棵键盘视图的膨胀，最大的单项）。 */
        ENSURE_VIEW("view"),

        /** 窗口尺寸、悬浮/停靠、平板小键盘等几何决策。 */
        CONFIGURE_WINDOW("configureWindow"),

        /** `InputDeviceManager.evaluateOnStartInputView`：决定这次是不是物理键盘输入。 */
        INPUT_DEVICE_EVAL("inputDevice"),

        /** `InputView.startInput`：把编辑器信息交给键盘，决定首帧之后第一个键的走向。 */
        INPUT_VIEW_START("startInput"),

        /** 角色/吉祥物的欢迎动作；属于动画语义，不参与延后。 */
        CHARACTER_WELCOME("welcome"),

        /** 导航条前景/背景重算：首帧可见像素。 */
        NAVBAR_REFRESH("navbar"),

        /** 系统深色/省电状态 → activeTheme：决定首帧用哪套调色板，见类注释的风险段。 */
        THEME_SYSTEM_STATE("theme"),

        /** 系统音效/触感开关：只影响按键反馈，首帧之后再做。 */
        FEEDBACK_SYSTEM_PREFS("feedback"),
    }

    /** 任务相对首帧的位置。 */
    enum class Placement {
        /** 首帧之前必须完成：决定第一帧的像素、几何或按键路由。 */
        BEFORE_FIRST_FRAME,

        /** 只影响首帧之后的行为，可以 `view.post {}`。 */
        AFTER_FIRST_FRAME,
    }

    /** 「85ms → 40ms」这件事在当前改动下能不能成立。 */
    enum class Verdict {
        /** 实测已经达标。 */
        ALREADY_WITHIN_BUDGET,

        /** 实测超预算，但把可延后任务全部挪走后能进预算。 */
        ACHIEVABLE_BY_DEFERRAL,

        /** 可延后任务全挪走仍然超预算：要么改架构，要么承认本轮不达标。 */
        NEEDS_ARCHITECTURE,
    }

    /**
     * 任务编排的唯一真相。新增任务时必须在这里显式表态，否则编译失败——避免以后有人
     * 悄悄把「首帧可见」的工作塞进 `post {}`。
     */
    fun placement(task: Task): Placement = when (task) {
        Task.ENSURE_VIEW,
        Task.CONFIGURE_WINDOW,
        Task.INPUT_DEVICE_EVAL,
        Task.INPUT_VIEW_START,
        Task.CHARACTER_WELCOME,
        Task.NAVBAR_REFRESH,
        Task.THEME_SYSTEM_STATE,
        -> Placement.BEFORE_FIRST_FRAME

        Task.FEEDBACK_SYSTEM_PREFS -> Placement.AFTER_FIRST_FRAME
    }

    /** 该任务能否挂到首帧之后执行。 */
    fun canDefer(task: Task): Boolean = placement(task) == Placement.AFTER_FIRST_FRAME

    /** 允许延后的任务（顺序即 [Task] 声明顺序）。 */
    fun deferrableTasks(): List<Task> = Task.entries.filter(::canDefer)

    /** 必须挡在首帧之前的任务。 */
    fun blockingTasks(): List<Task> = Task.entries.filterNot(::canDefer)

    /**
     * 按实测数据判断能否达标。
     *
     * @param measuredTotalMs 实测的 `onStartInputView` → 第一帧总耗时
     * @param deferrableMs 其中属于 [deferrableTasks] 的耗时（全部挪走后即可从首帧扣除）
     * @param targetMs 目标预算，默认 [TARGET_FIRST_FRAME_MS]
     */
    fun verdict(
        measuredTotalMs: Long,
        deferrableMs: Long,
        targetMs: Long = TARGET_FIRST_FRAME_MS,
    ): Verdict {
        if (measuredTotalMs <= targetMs) return Verdict.ALREADY_WITHIN_BUDGET
        val remaining = measuredTotalMs - deferrableMs.coerceAtLeast(0L)
        return if (remaining <= targetMs) Verdict.ACHIEVABLE_BY_DEFERRAL else Verdict.NEEDS_ARCHITECTURE
    }

    /** 延后可扣掉的耗时；负数/未知按 0 处理，不夸大收益。 */
    fun deferrableSavingMs(deferrableMs: Long): Long = deferrableMs.coerceAtLeast(0L)

    /** 全部延后任务挪走后的首帧耗时（不会小于 0）。 */
    fun remainingMs(measuredTotalMs: Long, deferrableMs: Long): Long =
        (measuredTotalMs - deferrableSavingMs(deferrableMs)).coerceAtLeast(0L)
}
