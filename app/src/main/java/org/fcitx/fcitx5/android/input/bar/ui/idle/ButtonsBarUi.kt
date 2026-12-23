/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar.ui.idle

import org.fcitx.fcitx5.android.data.theme.barInk
import android.content.Context
import android.content.SharedPreferences
import android.view.Gravity
import android.view.View
import android.widget.TextView
import org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences
import org.fcitx.fcitx5.android.input.toolbar.ToolbarLayout
import androidx.annotation.DrawableRes
import com.google.android.flexbox.AlignItems
import com.google.android.flexbox.FlexboxLayout
import com.google.android.flexbox.JustifyContent
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.bind
import org.fcitx.fcitx5.android.input.bar.ui.ToolButton
import org.fcitx.fcitx5.android.design.DesignTokens
import org.fcitx.fcitx5.android.utils.borderlessRippleDrawable
import org.fcitx.fcitx5.android.utils.circlePressHighlightDrawable
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui

class ButtonsBarUi(override val ctx: Context, private val theme: Theme) : Ui {

    override val root: FlexboxLayout = object : FlexboxLayout(ctx) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // Decide before Flexbox measures its children, including on the first frame
            // after a window resize or candidate-bar layout change.
            updateSettingsVisibility(View.MeasureSpec.getSize(widthMeasureSpec))
            // A scroll container first measures its child with an unspecified width.
            // Preserve the existing fit on the ordinary toolbar, allow overflow in the pill.
            val spec = if (View.MeasureSpec.getMode(widthMeasureSpec) == View.MeasureSpec.UNSPECIFIED) {
                val available = View.MeasureSpec.getSize(widthMeasureSpec)
                val tools = (0 until childCount).count { getChildAt(it).visibility != View.GONE }
                val minWidth = if (translating) tools * ctx.dp(DesignTokens.Size.touchTarget) else 0
                View.MeasureSpec.makeMeasureSpec(maxOf(minWidth, available), View.MeasureSpec.EXACTLY)
            } else widthMeasureSpec
            super.onMeasure(spec, heightMeasureSpec)
        }
    }.apply {
        alignItems = AlignItems.CENTER
        justifyContent = JustifyContent.SPACE_AROUND
    }

    private fun toolButton(@DrawableRes icon: Int) = ToolButton(ctx, icon, theme).also {
        val size = ctx.dp(DesignTokens.Size.touchTarget)
        root.addView(it, FlexboxLayout.LayoutParams(size, size))
    }

    val themeButton = org.fcitx.fcitx5.android.data.theme.MascotArtworkView(ctx).also {
        it.pose = org.fcitx.fcitx5.android.data.theme.MascotArtworkView.Pose.Typing
        it.animateScene = true
        it.requiresInputSession = true
        it.lifeScenesEnabled = true
        it.useSharedScene = true
        it.isClickable = true
        it.isFocusable = true
        val size = ctx.dp(DesignTokens.Size.touchTarget)
        root.addView(it, FlexboxLayout.LayoutParams(size, size))
    }

    val clipboardButton = toolButton(R.drawable.ic_clipboard).apply {
        contentDescription = ctx.getString(R.string.clipboard)
    }

    val translationButton = toolButton(R.drawable.ic_hy_translation).apply {
        contentDescription = ctx.getString(R.string.hy_translate)
    }

    val linkButton = toolButton(R.drawable.ic_baseline_sync_24).apply {
        contentDescription = ctx.getString(R.string.i18n_m2_toolbar_link)
    }

    val calculatorButton = toolButton(R.drawable.ic_calculator).apply {
        contentDescription = ctx.getString(R.string.i18n_m2_toolbar_calculator)
    }

    val voiceButton = toolButton(R.drawable.ic_baseline_keyboard_voice_24).apply {
        contentDescription = ctx.getString(R.string.i18n_m2_toolbar_voice)
    }

    /**
     * 26 键 / 九键切换按钮：候选栏工具栏上的文字按钮，显示当前布局（26 / 九），点一下切到另一种。
     *
     * 之所以放文字而不是图标：两种布局的差别用图标表达不出来，用户得一眼看出现在是哪一档。
     */
    val layoutButton = TextView(ctx).apply {
        gravity = Gravity.CENTER
        includeFontPadding = false
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        textSize = 20f
        isClickable = true
        isFocusable = true
        isSingleLine = true
        setTextColor(theme.barInk)
        applyToolButtonChrome(theme)
        theme.bind(this) { view, next -> view.applyToolButtonChrome(next) }
        // 不能在这里调 refreshLayoutLabel()：那时 layoutButton 还没赋值完成，会 NPE。
        text = "26"
        contentDescription = "${ctx.getString(R.string.i18n_m2_toolbar_layout)}：26 键"
    }

    /** 单行文字标签；主题换肤时也会被 [theme] 的 bind 回调重设颜色。 */
    private fun TextView.applyToolButtonChrome(theme: Theme) {
        background = if (ToolButton.disableAnimation) {
            circlePressHighlightDrawable(theme.keyPressHighlightColor)
        } else {
            borderlessRippleDrawable(theme.keyPressHighlightColor, ctx.dp(20))
        }
        setTextColor(theme.barInk)
    }

    /** 刷新按钮显示；由 KawaiiBarComponent 在点击后与候选栏重建时调用。 */
    internal fun refreshLayoutLabel(mode: org.fcitx.fcitx5.android.input.modes.SeeseaKeyboard) {
        val ink = org.fcitx.fcitx5.android.input.InputToolPreferences.handwritingOnKeyboard(ctx)
        inkModeButton.isSelected = ink
        inkModeButton.contentDescription = ctx.getString(if (ink) R.string.ink_mode_pad else R.string.ink_mode_keyboard)
        val label = ctx.getString(mode.labelRes)
        layoutButton.text = when (mode.id) {
            "pinyin_26" -> "26"
            "pinyin_9" -> "9"
            "sp_xiaohe" -> ctx.getString(R.string.custom_xh)
            "sp_ziranma" -> ctx.getString(R.string.custom_zrm)
            "sp_ms" -> ctx.getString(R.string.custom_ms)
            else -> label
        }
        layoutButton.textSize = when (layoutButton.text.length) {
            1 -> 22f
            2 -> 19f
            else -> 13f
        }
        layoutButton.contentDescription = ctx.getString(R.string.i18n_m2_toolbar_layout) + " · " + label
    }

    val inkModeButton = toolButton(R.drawable.ic_baseline_edit_24).apply {
        contentDescription = ctx.getString(R.string.ink_mode_keyboard) + " / " + ctx.getString(R.string.ink_mode_pad)
    }

    val moreButton = toolButton(R.drawable.ic_baseline_more_horiz_24).apply {
        contentDescription = ctx.getString(R.string.status_area)
    }

    val settingsButton = toolButton(R.drawable.ic_baseline_settings_24).apply {
        contentDescription = ctx.getString(R.string.open_input_method_settings)
        visibility = View.GONE
    }

    private fun updateSettingsVisibility(width: Int = root.width) {
        val size = ctx.dp(DesignTokens.Size.touchTarget)
        val available = width - root.paddingLeft - root.paddingRight
        val show = leading?.visibility == View.VISIBLE && available >= root.childCount * size
        val target = if (show) View.VISIBLE else View.GONE
        if (settingsButton.visibility != target) settingsButton.visibility = target
    }

    /**
     * 可选的前置按钮（例如「返回候选」箭头）：由 [org.fcitx.fcitx5.android.input.bar.ui.IdleUi]
     * 注入，始终排在最左，不进入工具栏排序配置。为 null 或不可见时不占位。
     */
    var leading: View? = null

    private val keyboardModes = org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore.of(ctx)
    private val preferences = ToolbarPreferences.preferences(ctx)
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "hidden" || key == "order" || key == null || key == org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore.KEY_ENABLED) root.post { rebuild() }
    }
    internal var translating = false
        set(value) {
            if (field == value) return
            field = value
            rebuild()
        }

    fun rebuild() {
        val views = mapOf("penguin" to themeButton, "layout" to layoutButton, "clipboard" to clipboardButton, "link" to linkButton,
            "translation" to translationButton, "calculator" to calculatorButton,
            "ink-mode" to inkModeButton, "voice" to voiceButton, "more" to moreButton, "settings" to settingsButton)
        val visible = ToolbarPreferences.visibleMain(ctx).toMutableList().apply {
            if (!ThemeManager.isCharacter(theme)) remove("penguin")
            if (translating) {
                // The language rail already owns the character during translation.
                remove("penguin")
                remove("more")
                remove("ink-mode")
                remove("translation")
            }
            add("settings")
        }
        val leadingView = leading?.takeIf { it.visibility == View.VISIBLE }
        root.justifyContent = if (leadingView == null) JustifyContent.SPACE_AROUND else JustifyContent.SPACE_BETWEEN
        if (leadingView == null && root.childCount == visible.size && visible.withIndex().all { (index, id) -> root.getChildAt(index) === views.getValue(id) }) {
            updateSettingsVisibility()
            return
        }
        root.removeAllViews()
        (leadingView as? View)?.let { view ->
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            // §13：「‹」与原左三点同槽同高（44dp 宽 × 候选条高 48dp），回退箭头落在原三点位置。
            root.addView(
                view,
                FlexboxLayout.LayoutParams(ctx.dp(44), ctx.dp(DesignTokens.Size.touchTarget)).apply {
                    flexShrink = 0f
                }
            )
        }
        visible.forEach { id ->
            root.addView(views.getValue(id), FlexboxLayout.LayoutParams(ctx.dp(DesignTokens.Size.touchTarget), ctx.dp(DesignTokens.Size.touchTarget)))
        }
        updateSettingsVisibility()
    }
    init {
        theme.bind(root) { _, _ -> rebuild() }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { preferences.registerOnSharedPreferenceChangeListener(preferenceListener); keyboardModes.addListener(preferenceListener); rebuild() }
            override fun onViewDetachedFromWindow(v: View) { preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener); keyboardModes.removeListener(preferenceListener) }
        })
    }
}
