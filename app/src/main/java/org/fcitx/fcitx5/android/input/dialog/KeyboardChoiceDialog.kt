/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.dialog

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.graphics.ColorUtils
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.glassKeySurface
import org.fcitx.fcitx5.android.ui.common.ImeDialogColors
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.localizedResources

/** Shared IME picker for language and keyboard size. Both are managed in Language and input. */
internal object KeyboardChoiceDialog {
    data class Choice(
        val title: String,
        val checked: Boolean,
        val summary: String? = null,
        val glyph: String? = null,
        @DrawableRes val icon: Int = 0,
        val onSelect: () -> Unit
    )

    fun show(context: Context, title: String, items: List<Choice>, showDialog: (Dialog) -> Unit) {
        val strings = context.localizedResources()
        val builder = materialDialogBuilder(context)
        val themed = builder.context
        val density = themed.resources.displayMetrics.density
        fun px(value: Int) = (value * density + 0.5f).toInt()
        val colors = ImeDialogColors.current()
        val accent = colors.accent
        val primaryText = colors.ink
        val secondaryText = colors.secondary
        val onAccent = colors.onAccent
        val cardSurface = colors.soft
        val cardOutline = colors.accent
        val selectedFill = colors.selectedFill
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
            text = title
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
        val cards = items.map { item ->
            val checked = item.checked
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
                        val face = rounded(if (checked) selectedFill else cardSurface).apply {
                            alpha = if (checked) 226 else 120
                        }
                        ThemeManager.activeTheme.glassKeySurface(face, px(20).toFloat(), px(1))
                    } else rounded(if (checked) selectedFill else cardSurface).apply {
                        if (!checked) setStroke(px(1), ColorUtils.setAlphaComponent(cardOutline, 64))
                    },
                    rounded(Color.WHITE)
                )
            }
            val leading = if (item.glyph != null) TextView(themed).apply {
                text = item.glyph
                textSize = 18f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (checked) onAccent else accent)
            } else ImageView(themed).apply {
                setImageResource(item.icon)
                imageTintList = ColorStateList.valueOf(if (checked) onAccent else accent)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            card.addView(
                leading,
                LinearLayout.LayoutParams(px(32), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = px(12)
                }
            )
            val labels = LinearLayout(themed).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(
                TextView(themed).apply {
                    text = item.title
                    textSize = 16f
                    if (checked) setTypeface(null, Typeface.BOLD)
                    setTextColor(if (checked) onAccent else primaryText)
                }
            )
            item.summary?.let { summary ->
                labels.addView(
                    TextView(themed).apply {
                        text = summary
                        textSize = 13f
                        setTextColor(if (checked) onAccent else secondaryText)
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = px(2) }
                )
            }
            card.addView(
                labels,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            if (glass && checked) card.addView(ImageView(themed).apply {
                setImageResource(R.drawable.ic_baseline_check_24)
                imageTintList = ColorStateList.valueOf(onAccent)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(px(22), px(22)).apply { marginStart = px(8) })
            card to item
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
            .setView(ScrollView(themed).apply { addView(content) }, 0, 0, 0, 0)
            .setCancelable(true)
            .create()
        dialog.setCanceledOnTouchOutside(true)
        cards.forEach { (card, item) ->
            card.setOnClickListener {
                dialog.dismiss()
                item.onSelect()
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
        showDialog(dialog)
        // 服务统一按主题 backgroundDimAmount 压暗；这里按 P1 的面板参考再加一档，面板关闭即恢复。
        dialog.window?.setDimAmount(0.5f)
        // P1 的面板宽约屏宽 82%；自定义 setView 不继承 Material 的 minWidth，显式定宽。
        val panelWidth = (themed.resources.displayMetrics.widthPixels - px(64)).coerceAtMost(px(560))
        dialog.window?.setLayout(panelWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
}
