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
import org.fcitx.fcitx5.android.input.toolbar.ToolbarActions
import org.fcitx.fcitx5.android.input.toolbar.LiftTools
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

    val systemSettingsButton = toolButton(LiftTools.icon(ToolbarLayout.SYSTEM_SETTINGS_ID)).apply {
        contentDescription = ctx.getString(R.string.toolbar_system_settings)
    }

    val nightButton = toolButton(LiftTools.icon(ToolbarLayout.NIGHT_ID))

    internal fun refreshAppearance() {
        nightButton.setIcon(LiftTools.icon(ToolbarLayout.NIGHT_ID))
        nightButton.contentDescription = ToolbarActions.appearanceDescription(ctx)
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

    val moreButton = toolButton(LiftTools.icon(ToolbarLayout.MORE_ID)).apply {
        contentDescription = ctx.getString(R.string.status_area)
    }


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
        refreshAppearance()
        val views = mapOf("penguin" to themeButton, "layout" to layoutButton, "clipboard" to clipboardButton, "link" to linkButton,
            "translation" to translationButton, "calculator" to calculatorButton,
            ToolbarLayout.NIGHT_ID to nightButton, ToolbarLayout.SYSTEM_SETTINGS_ID to systemSettingsButton,
            "ink-mode" to inkModeButton, "voice" to voiceButton, "more" to moreButton)
        val visible = ToolbarPreferences.visibleMain(ctx).toMutableList().apply {
            if (!ThemeManager.isCharacter(theme)) remove("penguin")
            if (translating) {
                // The language rail already owns the character during translation.
                remove("penguin")
                remove("more")
                remove("ink-mode")
                remove("translation")
            }
        }
        if (root.childCount == visible.size &&
            visible.withIndex().all { (index, id) -> root.getChildAt(index) === views.getValue(id) }) return
        root.removeAllViews()
        visible.forEach { id ->
            root.addView(views.getValue(id), FlexboxLayout.LayoutParams(ctx.dp(DesignTokens.Size.touchTarget), ctx.dp(DesignTokens.Size.touchTarget)))
        }
    }
    init {
        theme.bind(root) { _, _ -> rebuild() }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { preferences.registerOnSharedPreferenceChangeListener(preferenceListener); keyboardModes.addListener(preferenceListener); rebuild() }
            override fun onViewDetachedFromWindow(v: View) { preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener); keyboardModes.removeListener(preferenceListener) }
        })
    }
}
