/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.clipboard

import org.fcitx.fcitx5.android.data.theme.popupFill
import org.fcitx.fcitx5.android.data.theme.panelBackground
import org.fcitx.fcitx5.android.input.ports.TextOutputPort
import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ViewAnimator
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.graphics.ColorUtils
import androidx.transition.Fade
import androidx.transition.TransitionManager
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.bar.ui.ToolButton
import org.fcitx.fcitx5.android.utils.borderlessRippleDrawable
import splitties.dimensions.dp
import splitties.views.backgroundColor
import splitties.views.dsl.coordinatorlayout.coordinatorLayout
import splitties.views.dsl.coordinatorlayout.defaultLParams
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.margin
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.recyclerview.recyclerView

class ClipboardUi(override val ctx: Context, private val theme: Theme) : Ui {

    val recyclerView = recyclerView {
        addItemDecoration(SpacesItemDecoration(dp(ClipboardGrid.INSET_DP)))
    }

    val enableUi = ClipboardInstructionUi.Enable(ctx, theme)

    val emptyUi = ClipboardInstructionUi.Empty(ctx, theme)

    val viewAnimator =  view(::ViewAnimator) {
        add(recyclerView, lParams(matchParent, matchParent))
        add(emptyUi.root, lParams(matchParent, matchParent))
        add(enableUi.root, lParams(matchParent, matchParent))
    }

    private val keyBorder by ThemeManager.prefs.keyBorder
    private val disableAnimation by AppPrefs.getInstance().advanced.disableAnimation
    private val scenery = ClipboardSceneryView(ctx, theme)

    /**
     * 候选栏：点按装饰场景后，把最近几条剪贴板内容列成一排可横向滑动的小药丸，
     * 只有点选其中一条才会真正插入到输入框；隐藏时高度为 0，不占用任何空间。
     */
    private val candidateChips = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), 0, dp(10), 0)
    }

    val candidateStrip = HorizontalScrollView(ctx).apply {
        visibility = View.GONE
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        // 与键盘候选栏同色，横向可滚动，不抢装饰场景的视觉。
        panelBackground(theme) { it.barColor }
        addView(
            candidateChips,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }

    /** 点选候选栏中的一条时回调其完整文本。 */
    var onCandidatePicked: TextOutputPort? = null

    /** In-window long-press actions; a popup window cannot reliably attach inside the IME. */
    val actionSheet = ClipboardActionSheet(ctx, theme)

    private companion object {
        /** 撤销提示的展示时长；与删除后「3 秒内可点」的产品约定一致。 */
        const val UNDO_SNACKBAR_MS = 3_000L
    }

    private var undoSnackbarAction: (() -> Unit)? = null
    private var undoSnackbarToken = 0

    /**
     * 窗口内自绘的删除撤销条。
     *
     * IME 不能用 Toast / Dialog（会盖住输入区或抢走输入焦点），所以在剪贴板窗口底部
     * 叠一条纯 TextView：3 秒后自动隐藏，点击调用与常驻「撤销」按钮相同的快照回滚。
     * 它只覆盖在列表底部，作为独立图层显示，不参与 [layoutScenery] 的高度计算，
     * 因此不会挤掉候选条。
     */
    val undoSnackbar = TextView(ctx).apply {
        visibility = View.GONE
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(16), dp(10), dp(16), dp(10))
        themeText(theme) { it.popupTextColor }
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            popupFill(theme) { it.popupBackgroundColor }
        }
        isClickable = true
        // 提示条不抢输入焦点，避免打断正在进行的键盘输入。
        isFocusable = false
        setOnClickListener {
            val action = undoSnackbarAction
            hideUndoSnackbar()
            action?.invoke()
        }
    }

    /** 显示删除撤销提示；[message] 形如「已删除 N 条 · 撤销」。 */
    fun showUndoSnackbar(message: String, onUndo: () -> Unit) {
        undoSnackbarAction = onUndo
        undoSnackbar.text = message
        undoSnackbarToken++
        val token = undoSnackbarToken
        undoSnackbar.visibility = View.VISIBLE
        undoSnackbar.postDelayed({
            // 期间又删了一批或用户已点过，就不要再隐藏新提示。
            if (token == undoSnackbarToken) hideUndoSnackbar()
        }, UNDO_SNACKBAR_MS)
    }

    internal fun showDeleteUndoSnackbar(count: Int, onUndo: () -> Unit) {
        val message = ctx.getString(R.string.num_items_deleted, count) + " · " + ctx.getString(R.string.undo)
        showUndoSnackbar(message, onUndo)
    }

    /** 收起提示并作废其中的回调；常驻「撤销」被点击时也会调用，保证二者互斥。 */
    fun hideUndoSnackbar() {
        undoSnackbarToken++
        undoSnackbar.visibility = View.GONE
        undoSnackbarAction = null
    }

    override val root = coordinatorLayout {
        if (!keyBorder) {
            panelBackground(theme) { it.barColor }
        }
        add(scenery, defaultLParams(matchParent, 0))
        add(viewAnimator, defaultLParams(matchParent, matchParent))
        // 候选栏在 z 序上盖在列表之上，但位置紧贴装饰场景下方；隐藏时高度为 0。
        add(candidateStrip, defaultLParams(matchParent, 0))
        // 撤销提示叠在列表底部，位于动作面板之下，不改变任何既有控件的高度。
        add(undoSnackbar, defaultLParams {
            width = matchParent
            height = wrapContent
            gravity = Gravity.BOTTOM
            margin = dp(16)
        })
        add(actionSheet.root, defaultLParams(matchParent, matchParent))
    }

    init {
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layoutScenery() }
        scenery.onFamilyChanged = { root.post { layoutScenery() } }
    }

    /**
     * Reserve room for the scene above readable cards while keeping at least three quarters
     * of the panel available for clipboard content. 候选栏可见时把列表整体再下移一行，
     * 候选栏隐藏（高度 0）时结果与改动前完全一致。
     */
    private fun layoutScenery() {
        val height = ClipboardSceneryPolicy.headerHeight(root.height, root.dp(96), scenery.hasScenery)
        val stripHeight = if (candidateStrip.visibility == View.VISIBLE) root.dp(40) else 0
        val sceneParams = scenery.layoutParams as CoordinatorLayout.LayoutParams
        val listParams = viewAnimator.layoutParams as CoordinatorLayout.LayoutParams
        val stripParams = candidateStrip.layoutParams as? CoordinatorLayout.LayoutParams
        if (sceneParams.height != height) { sceneParams.height = height; scenery.layoutParams = sceneParams }
        if (stripParams != null && (stripParams.height != stripHeight || stripParams.topMargin != height)) {
            stripParams.height = stripHeight
            stripParams.topMargin = height
            candidateStrip.layoutParams = stripParams
        }
        val offset = height + stripHeight
        if (listParams.topMargin != offset) { listParams.topMargin = offset; viewAnimator.layoutParams = listParams }
    }

    /**
     * 列出候选：`entries` 是 (候选栏上的短标签, 完整文本)。标签只用于显示，
     * 点选时回调完整文本，随后收起候选栏。
     */
    fun showCandidates(entries: List<Pair<String, String>>) =
        showChips(entries.map { (label, text) -> label to { onCandidatePicked?.commit(text); Unit } })

    fun showChips(entries: List<Pair<String, () -> Unit>>) {
        candidateChips.removeAllViews()
        if (entries.isEmpty() || !powerButton.isChecked) {
            hideCandidates()
            return
        }
        val chipHeight = root.dp(32)
        entries.forEach { (label, action) ->
            candidateChips.addView(
                chipView(label, action, chipHeight),
                ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, chipHeight).apply {
                    rightMargin = root.dp(6)
                }
            )
        }
        candidateStrip.visibility = View.VISIBLE
        layoutScenery()
        candidateStrip.post { if (candidateStrip.isAttachedToWindow) candidateStrip.scrollTo(0, 0) }
    }

    fun hideCandidates() {
        if (candidateStrip.visibility != View.VISIBLE && candidateChips.childCount == 0) return
        candidateChips.removeAllViews()
        candidateStrip.visibility = View.GONE
        layoutScenery()
    }

    /** 单个候选药丸：单行、超长省略，点击后先回调再收起候选栏。 */
    private fun chipView(label: String, action: () -> Unit, chipHeight: Int) = TextView(ctx).apply {
        text = label
        textSize = 13f
        maxLines = 1
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        setPadding(dp(14), 0, dp(14), 0)
        themeText(theme) { it.candidateTextColor }
        background = GradientDrawable().apply {
            cornerRadius = chipHeight / 2f
            // 药丸底色在键盘栏色与文字色之间轻微混合，深浅主题都能看出边界。
            themeColor(theme) {
                ColorUtils.blendARGB(it.barColor, it.keyTextColor, if (it.isDark) 0.18f else 0.10f)
            }
        }
        isClickable = true
        isFocusable = true
        contentDescription = label
        setOnClickListener {
            hideCandidates()
            action()
        }
    }

    fun setSceneActive(active: Boolean) = scenery.setPanelActive(active)

    /** Tap / long press on the decorative scenery act on the newest clipboard entry. */
    fun onSceneryAction(tap: () -> Unit, longPress: () -> Unit) {
        org.fcitx.fcitx5.android.data.InputFeedbacks.bindPressHaptic(scenery)
        scenery.onSceneryTap = tap
        scenery.onSceneryLongPress = longPress
    }

    val deleteAllButton = ToolButton(ctx, R.drawable.ic_baseline_delete_sweep_24, theme).apply {
        contentDescription = ctx.getString(R.string.delete_all)
    }

    val sendCurrentButton = ToolButton(ctx, R.drawable.ic_baseline_send_24, theme).apply {
        contentDescription = ctx.getString(R.string.i18n_input_clip_send_current_desc)
    }

    val powerButton = android.widget.Switch(ctx).apply {
        showText = false
        gravity = android.view.Gravity.CENTER
        val diameter = dp(24)
        switchMinWidth = diameter * 2
        isSaveEnabled = false
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        // OEM switch tracks can be translucent even after tinting. Draw an
        // opaque track against the candidate surface, independent of key ink.
        val ink = theme.barInk
        val surface = if (ColorUtils.calculateLuminance(ink) > .18)
            android.graphics.Color.BLACK else android.graphics.Color.WHITE
        val accent = ColorUtils.setAlphaComponent(theme.accentKeyBackgroundColor, 255)
        val active = if (ColorUtils.calculateContrast(accent, surface) >= 4.5 &&
            ColorUtils.calculateContrast(accent, ColorUtils.setAlphaComponent(theme.barColor, 255)) >= 3.0
        ) accent else ink
        trackTintList = null
        trackDrawable = GradientDrawable().apply {
            setSize(diameter * 2, diameter)
            cornerRadius = diameter / 2f
            setColor(android.content.res.ColorStateList(states, intArrayOf(active,
                ColorUtils.blendARGB(surface, ink, .15f))))
            setStroke(dp(1), android.content.res.ColorStateList(states, intArrayOf(active, ink)))
        }
        thumbTintList = null
        // Switch subtracts drawable optical insets when computing travel.
        // Keep full square bounds and shrink only the painted circle.
        thumbDrawable = object : GradientDrawable() {
            override fun draw(canvas: android.graphics.Canvas) {
                val save = canvas.save()
                canvas.scale(.75f, .75f, bounds.exactCenterX(), bounds.exactCenterY())
                super.draw(canvas)
                canvas.restoreToCount(save)
            }
        }.apply {
            shape = GradientDrawable.OVAL
            setSize(diameter, diameter)
            setColor(android.content.res.ColorStateList(states, intArrayOf(surface, ink)))
        }
        splitTrack = false
        contentDescription = ctx.getString(R.string.clipboard_disable)
    }

    private val mascot = MascotArtworkView(ctx).apply {
        pose = MascotArtworkView.Pose.Standing
        hideWhenOriginal = true
        lifeScenesEnabled = true
        useSharedScene = true
        requiresInputSession = true
        animateScene = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = ctx.getString(R.string.i18n_input_clip_mascot_desc)
    }

    fun cancelReaction() = mascot.stopPreview()

    fun reactToClipboard(action: org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action) {
        mascot.playActionWhenReady(action)
    }

    fun setCharacterClickListener(action: () -> Unit) {
        org.fcitx.fcitx5.android.data.InputFeedbacks.bindPressHaptic(mascot)
        mascot.setOnClickListener { action() }
    }

    private val extensionRow = horizontalLayout {
        gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
        add(mascot, lParams(dp(40), dp(40)))
        add(powerButton, lParams(dp(48), dp(40)))
        add(sendCurrentButton, lParams(dp(48), dp(40)))
        add(deleteAllButton, lParams(dp(40), dp(40)))
    }

    /** Keep every action reachable when the title and system font leave a narrow toolbar. */
    val extension = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = true
        isFillViewport = true
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(12))
        addView(extensionRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
    private fun setDeleteButtonShown(enabled: Boolean) {
        deleteAllButton.visibility = if (enabled) View.VISIBLE else View.INVISIBLE
    }

    fun switchUiByState(state: ClipboardStateMachine.State) {
        val listening = state != ClipboardStateMachine.State.EnableListening
        powerButton.contentDescription = ctx.getString(if (listening) R.string.clipboard_disable else R.string.clipboard_enable)
        powerButton.isChecked = listening
        sendCurrentButton.visibility = if (listening) View.VISIBLE else View.INVISIBLE
        // 列表变空或监听被关闭时，先前列出的候选已无意义，直接收起。
        if (state != ClipboardStateMachine.State.Normal) hideCandidates()
        // Never keep clipboard text in a fading overlay once listening stops.
        if (!listening) {
            TransitionManager.endTransitions(root)
            recyclerView.itemAnimator?.endAnimations()
        } else if (!disableAnimation) {
            TransitionManager.beginDelayedTransition(root, Fade().apply { duration = 100L })
        }
        when (state) {
            ClipboardStateMachine.State.Normal -> {
                viewAnimator.displayedChild = 0
                setDeleteButtonShown(true)
            }
            ClipboardStateMachine.State.AddMore -> {
                viewAnimator.displayedChild = 1
                setDeleteButtonShown(false)
            }
            ClipboardStateMachine.State.EnableListening -> {
                viewAnimator.displayedChild = 2
                setDeleteButtonShown(false)
            }
        }
    }
}
