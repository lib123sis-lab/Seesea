// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.calculator.CalculatorState

/**
 * 设置里的独立计算器。
 *
 * 复用键盘同款 [CalculatorState]（四则运算、十进制精度、可回删），所以「1+1=2」是真算出来的，
 * 不是占位页。键盘工具栏里的计算器入口属于键盘面板，这里只提供设置侧入口，避免两处各写一套算法。
 */
class CalculatorFragment : Fragment() {
    private var state: CalculatorState? = null
    private var expressionView: TextView? = null
    private var resultView: TextView? = null

    override fun onCreateView(
        inflater: android.view.LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val context = requireContext()
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val calculator = CalculatorState()
        state = calculator

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        val expression = TextView(context).apply {
            gravity = Gravity.END
            textSize = 20f
            text = calculator.expression
        }
        val result = TextView(context).apply {
            gravity = Gravity.END
            textSize = 34f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        root.addView(expression, matchWidth())
        root.addView(result, matchWidth())
        expressionView = expression
        resultView = result

        val rows = listOf(
            listOf("C", "⌫", "÷", "×"),
            listOf("7", "8", "9", "−"),
            listOf("4", "5", "6", "+"),
            listOf("1", "2", "3", "="),
            listOf("0", ".", "")
        )
        rows.forEach { keys ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, (6 * density).toInt(), 0, 0)
            }
            keys.forEach { key ->
                if (key.isEmpty()) {
                    row.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
                } else {
                    row.addView(
                        Button(context).apply {
                            text = key
                            textSize = 22f
                            minHeight = 0
                            minimumHeight = 0
                            setOnClickListener { press(key) }
                        },
                        LinearLayout.LayoutParams(0, (56 * density).toInt(), 1f).apply {
                            marginStart = (4 * density).toInt()
                            marginEnd = (4 * density).toInt()
                        }
                    )
                }
            }
            root.addView(row, matchWidth())
        }
        refresh()
        return root
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun press(key: String) {
        val calculator = state ?: return
        if (key == "=") {
            refresh()
            return
        }
        try {
            calculator.press(key)
        } catch (_: IllegalArgumentException) {
            return
        }
        refresh()
    }

    private fun refresh() {
        val calculator = state ?: return
        expressionView?.text = calculator.expression
        val error = calculator.error
        val value = calculator.result
        resultView?.text = when {
            !error.isNullOrEmpty() -> error
            value != null -> "= $value"
            else -> ""
        }
    }
}
