/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.util.TypedValue
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.allViews
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.iceKeyboardPalette
import org.fcitx.fcitx5.android.data.theme.importedLayout
import splitties.views.dsl.constraintlayout.bottomToBottomOf
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.topToTopOf
import splitties.views.dsl.core.add
import splitties.views.imageResource

/** Geometry and state-dependent key faces for the four rows and their shared side column. */
internal class NineKeySentenceKeys(
    private val keyboard: NineKeySentenceKeyboard,
    private val keyRows: List<ConstraintLayout>,
    private val theme: Theme,
    private val sideColumn: NineKeySideColumn,
) {
    companion object {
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
            val keyboardWidth = keyboard.width
            if (keyboardWidth > 0) {
                return (keyboardWidth * SIDE_COLUMN_FRACTION + 0.5f).toInt()
            }
            return (sideColumn.requestedWidthDp * keyboard.resources.displayMetrics.density + 0.5f).toInt()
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

    fun resize(w: Int) {
        if (w <= 0) return
        // 拖出来的宽度只在还能装进键盘时保留，换视口后回到 12%。
        if (sideColumnWidthOverridePx >= w / 2) sideColumnWidthOverridePx = 0
        applySideColumnWidth(sideColumnWidth)
    }

    // Keep the editor action while the composing arrow temporarily owns the key.
    private var returnActionDrawable: Int = R.drawable.ic_baseline_search_24

    init {
        with(keyboard) {
            this@NineKeySentenceKeys.keyRows.forEach { row ->
                if (row.id == View.NO_ID) row.id = View.generateViewId()
                row.updateLayoutParams<ConstraintLayout.LayoutParams> {
                    marginStart = sideColumnWidth
                }
            }
            add(
                sideColumn,
                lParams(width = sideColumnWidth, height = 0) {
                    topToTopOf(this@NineKeySentenceKeys.keyRows[0])
                    bottomToBottomOf(this@NineKeySentenceKeys.keyRows[3])
                    leftOfParent()
                }
            )
        }
        sideColumn.showIdle()
        theme.importedLayout()?.let {
            val geometry = it.geometry(keyboard.resources.configuration.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE)
            ImportedRows.positionNine(geometry, keyRows, 1f - RETURN_COLUMN_WIDTH)
        }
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
        keyboard.refreshKeyLabels()
        // L5: live width drag from 48 to 56dp; keep the 3x3 grid's left margin and the column
        // itself in step without rebuilding the keyboard. 拖动值优先于 12% 的默认比例。
        sideColumn.onWidthChanged = { widthDpValue ->
            val px = (widthDpValue * keyboard.resources.displayMetrics.density + 0.5f).toInt()
            sideColumnWidthOverridePx = px
            applySideColumnWidth(px)
        }
    }

    /**
     * 右列第 2 行两态：空闲 = 表情，输入态 = 清除
     * （[R.drawable.ic_toolbar_close_24]）。图标复用主题的 Alternative/Accent 着色，不写死颜色。
     */
    fun refreshRightColumnKey(composing: Boolean) {
        val contextKey = keyboard.findViewById<ImageTextKeyView>(R.id.button_nine_context)
        contextKey?.let { view ->
            if (composing) {
                view.img.visibility = View.GONE
                view.img.imageResource = 0
                view.mainText.visibility = View.VISIBLE
                view.mainText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                view.mainText.text = keyboard.context.getString(R.string.i18n_ninekey_clear)
            } else {
                view.img.visibility = View.VISIBLE
                view.mainText.visibility = View.GONE
                val size = (24 * keyboard.resources.displayMetrics.density).toInt()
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
        val output = keyboard.findViewById<ImageKeyView>(R.id.button_return)
        if (composing) {
            output?.img?.imageResource = if (theme.iceKeyboardPalette() != null)
                R.drawable.ic_baseline_keyboard_return_24 else R.drawable.symbol_arrow
        } else {
            // setReturnDrawable 同时恢复内容描述（下一项/完成/发送/搜索/回车）。
            output?.setReturnDrawable(returnActionDrawable)
        }
    }

    fun updateReturnDrawable(drawable: Int) {
        returnActionDrawable = drawable
        keyboard.findViewById<ImageKeyView>(R.id.button_return).setReturnDrawable(drawable)
    }
}
