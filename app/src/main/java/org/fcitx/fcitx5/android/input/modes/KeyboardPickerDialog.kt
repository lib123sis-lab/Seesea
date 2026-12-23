/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.modes

import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.data.theme.glassKeySurface
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.localizedResources
import org.fcitx.fcitx5.android.input.FcitxInputMethodService

/** Presentation only. Session ownership is checked by the caller on selection. */
internal class KeyboardPickerDialog(
    private val context: Context,
    private val service: FcitxInputMethodService,
) {
    fun show(
        checkedId: String,
        onSelect: (SeeseaKeyboard) -> Unit,
        onDismiss: () -> Unit,
    ) {
        val pickerPrefs = service.getSharedPreferences(KeyboardPickerPanel.PREFS, Context.MODE_PRIVATE)
        val items = KeyboardPickerPanel.ordered(pickerPrefs)
        if (items.isEmpty()) return
        val strings = context.localizedResources()
        val builder = materialDialogBuilder(context)
        // P1 卡片列表：Material 对话框负责居中圆角与压暗，内容自己画标题、齿轮、Seesea 分组和
        // 胶囊行；选中项用主题主色整卡高亮，其余用 surface 容器色，不再依赖平台单选圆点。
        val themed = builder.context
        val density = themed.resources.displayMetrics.density
        fun px(value: Int) = (value * density + 0.5f).toInt()
        val colors = org.fcitx.fcitx5.android.ui.common.ImeDialogColors.current()
        val accent = colors.accent
        val primaryText = colors.ink
        val secondaryText = colors.secondary
        val onAccent = colors.onAccent
        val cardSurface = colors.soft
        val cardOutline = colors.accent
        val glass = ThemeManager.glassActive
        if (!glass) builder.setBackground(colors.background(themed))

        fun rounded(color: Int, radiusDp: Int = 20): GradientDrawable =
            GradientDrawable().apply {
                setColor(color)
                cornerRadius = px(radiusDp).toFloat()
            }

        val content = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(4), px(16), px(16))
        }
        // P1：标题行居中，齿轮在同一条右缘；居中圆角与压暗由 Material 对话框窗口提供。
        val titleRow = FrameLayout(themed)
        content.addView(
            titleRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(56))
        )
        val titleView = TextView(themed).apply {
            text = strings.getString(R.string.i18n_m2_mode_picker_title)
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(primaryText)
            setTypeface(null, Typeface.BOLD)
        }
        titleRow.addView(
            titleView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                leftMargin = px(48)
                rightMargin = px(48)
            }
        )
        val ripple = themed.obtainStyledAttributes(
            intArrayOf(android.R.attr.selectableItemBackgroundBorderless)
        ).let { typed ->
            val drawable = typed.getDrawable(0)
            typed.recycle()
            drawable
        }
        val gear = ImageButton(themed).apply {
            setImageResource(R.drawable.ic_baseline_settings_24)
            imageTintList = ColorStateList.valueOf(primaryText)
            contentDescription = strings.getString(R.string.settings_home_row_language)
            background = ripple
            setPadding(px(12), px(12), px(12), px(12))
        }
        titleRow.addView(
            gear,
            FrameLayout.LayoutParams(px(48), px(48), Gravity.END or Gravity.CENTER_VERTICAL)
        )
        // 只保留 Seesea 一个分组；条目读「语言与键盘」同一份 enabled/order 契约。
        content.addView(
            TextView(themed).apply {
                text = strings.getString(R.string.settings_index_title)
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                setTextColor(primaryText)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = px(8)
                topMargin = px(4)
                bottomMargin = px(8)
            }
        )
        val cards = items.map { keyboard ->
            val checked = keyboard.id == checkedId
            val card = LinearLayout(themed).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(64)
                setPadding(px(16), px(10), px(16), px(10))
                isClickable = true
                isFocusable = true
                isSelected = checked
                background = RippleDrawable(
                    ColorStateList.valueOf(
                        ColorUtils.setAlphaComponent(if (checked) onAccent else accent, 40)
                    ),
                    if (glass) {
                        val face = rounded(if (checked) accent else cardSurface).apply {
                            alpha = if (checked) 226 else 120
                        }
                        ThemeManager.activeTheme.glassKeySurface(face, px(20).toFloat(), px(1))
                    } else rounded(if (checked) accent else cardSurface).apply {
                        if (!checked) setStroke(px(1), ColorUtils.setAlphaComponent(cardOutline, 64))
                    },
                    rounded(Color.WHITE)
                )
            }
            card.addView(
                TextView(themed).apply {
                    text = keyboard.glyph()
                    textSize = 18f
                    gravity = Gravity.CENTER
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (checked) onAccent else accent)
                },
                LinearLayout.LayoutParams(px(32), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = px(12)
                }
            )
            val labels = LinearLayout(themed).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(
                TextView(themed).apply {
                    text = strings.getString(keyboard.titleRes())
                    textSize = 16f
                    if (checked) setTypeface(null, Typeface.BOLD)
                    setTextColor(if (checked) onAccent else primaryText)
                }
            )
            labels.addView(
                TextView(themed).apply {
                    text = keyboard.summary(strings)
                    textSize = 13f
                    setTextColor(
                        if (checked) onAccent
                        else secondaryText
                    )
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = px(2) }
            )
            card.addView(
                labels,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            if (glass && checked) card.addView(android.widget.ImageView(themed).apply {
                setImageResource(R.drawable.ic_baseline_check_24)
                imageTintList = ColorStateList.valueOf(onAccent)
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(px(22), px(22)).apply { marginStart = px(8) })
            card to keyboard
        }
        cards.forEachIndexed { index, (card, _) ->
            content.addView(
                card,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (index != cards.lastIndex) bottomMargin = px(8)
                }
            )
        }
        val dialog = builder
            .setView(android.widget.ScrollView(themed).apply { addView(content) }, 0, 0, 0, 0)
            .setCancelable(true)
            .create()
        dialog.setCanceledOnTouchOutside(true)
        cards.forEach { (card, keyboard) ->
            card.setOnClickListener {
                dialog.dismiss()
                if (keyboard.id != checkedId) onSelect(keyboard)
            }
        }
        gear.setOnClickListener {
            dialog.dismiss()
            val intent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_RUN
                putExtra(MainActivity.EXTRA_SETTINGS_ROUTE, SettingsRoute.LanguageAndInput)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            }
            runCatching { context.startActivity(intent) }
                .onFailure { Log.e(javaClass.simpleName, "open language settings failed", it) }
        }
        service.showDialog(dialog, onDismiss = onDismiss)
        // 服务统一按主题 backgroundDimAmount 压暗；这里按 P1 的面板参考再加一档，面板关闭即恢复。
        dialog.window?.setDimAmount(0.5f)
        // P1 的面板宽约屏宽 82%；自定义 setView 不继承 Material 的 minWidth，显式定宽。
        val panelWidth = (themed.resources.displayMetrics.widthPixels - px(64)).coerceAtMost(px(560))
        dialog.window?.setLayout(panelWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun SeeseaKeyboard.titleRes(): Int = when (this) {
        SeeseaKeyboard.PINYIN_26 -> R.string.settings_language_mode_pinyin_26
        SeeseaKeyboard.PINYIN_9 -> R.string.settings_language_mode_pinyin_9
        SeeseaKeyboard.HANDWRITING -> R.string.settings_language_mode_handwriting
        SeeseaKeyboard.ENGLISH -> R.string.settings_language_mode_english
        SeeseaKeyboard.WUBI -> labelRes
        SeeseaKeyboard.STROKE -> labelRes
        SeeseaKeyboard.JAPANESE -> labelRes
        SeeseaKeyboard.KOREAN -> labelRes
        SeeseaKeyboard.FRENCH -> labelRes
        SeeseaKeyboard.GERMAN -> labelRes
        SeeseaKeyboard.RUSSIAN -> labelRes
        SeeseaKeyboard.XIAOHE, SeeseaKeyboard.ZIRANMA, SeeseaKeyboard.MICROSOFT -> labelRes
    }

    private fun SeeseaKeyboard.glyph(): String = when (this) {
        SeeseaKeyboard.PINYIN_26 -> "拼"
        SeeseaKeyboard.PINYIN_9 -> "拼"
        SeeseaKeyboard.HANDWRITING -> "写"
        SeeseaKeyboard.ENGLISH -> "A"
        SeeseaKeyboard.WUBI -> "五"
        SeeseaKeyboard.STROKE -> "一"
        SeeseaKeyboard.JAPANESE -> "あ"
        SeeseaKeyboard.KOREAN -> "한"
        SeeseaKeyboard.FRENCH -> "Fr"
        SeeseaKeyboard.GERMAN -> "De"
        SeeseaKeyboard.RUSSIAN -> "Я"
        SeeseaKeyboard.XIAOHE, SeeseaKeyboard.ZIRANMA, SeeseaKeyboard.MICROSOFT -> "双"
    }

    private fun SeeseaKeyboard.summary(strings: android.content.res.Resources): String = when (this) {
        SeeseaKeyboard.PINYIN_26 -> strings.getString(R.string.settings_language_mode_desc_pinyin_26)
        SeeseaKeyboard.PINYIN_9 -> strings.getString(R.string.settings_language_mode_desc_pinyin_9)
        SeeseaKeyboard.HANDWRITING -> strings.getString(
            if (InputToolPreferences.enabled(service, InputToolPreferences.Tool.HANDWRITING))
                R.string.settings_language_mode_handwriting_on
            else R.string.settings_language_mode_handwriting_off
        )
        // P1 的 Alphabet 行写 QWERTY；M-15 只要求显示名是「英语」，底层 ID 不动。
        SeeseaKeyboard.ENGLISH -> "QWERTY"
        SeeseaKeyboard.WUBI -> strings.getString(R.string.layout_wubi_summary)
        SeeseaKeyboard.STROKE -> strings.getString(R.string.layout_stroke_summary)
        SeeseaKeyboard.JAPANESE -> strings.getString(R.string.layout_ja_summary)
        SeeseaKeyboard.KOREAN -> strings.getString(R.string.layout_ko_summary)
        SeeseaKeyboard.FRENCH -> "AZERTY"
        SeeseaKeyboard.GERMAN -> "QWERTZ"
        SeeseaKeyboard.RUSSIAN -> "ЙЦУКЕН"
        SeeseaKeyboard.XIAOHE, SeeseaKeyboard.ZIRANMA, SeeseaKeyboard.MICROSOFT -> strings.getString(R.string.sp_summary)
    }
}
