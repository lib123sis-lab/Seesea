/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import org.fcitx.fcitx5.android.R

/** Pure code-point inspection of text actually returned by Android's editor. */
internal object EnglishSpacingAnalysis {
    enum class Problem { EMPTY, NORMAL_ASCII, REAL_EXTRA_SPACES, FULLWIDTH_ASCII, OTHER }

    data class Result(val problem: Problem, val length: Int, val codePoints: String)

    fun inspect(value: String): Result {
        if (value.isEmpty()) return Result(Problem.EMPTY, 0, "")
        val points = ArrayList<Int>(value.length)
        var position = 0
        while (position < value.length) {
            val point = Character.codePointAt(value, position)
            points.add(point)
            position += Character.charCount(point)
        }
        val hex = points.take(64).joinToString(" ") { "U+%04X".format(java.util.Locale.ROOT, it) } +
            if (points.size > 64) " …" else ""
        val problem = when {
            points.any { it in 0xFF01..0xFF5E || it == 0x3000 } -> Problem.FULLWIDTH_ASCII
            // Clearly distinguish literal inter-letter U+0020 from one legitimate word boundary.
            value.matches(Regex("(?i)^[a-z](?: [a-z]){2,}$")) -> Problem.REAL_EXTRA_SPACES
            points.all { it in 0x20..0x7E } -> Problem.NORMAL_ASCII
            else -> Problem.OTHER
        }
        return Result(problem, points.size, hex)
    }

    fun explain(context: Context, problem: Problem, value: String): String = when (problem) {
        Problem.EMPTY -> context.getString(R.string.i18n_fix2_spacing_empty)
        Problem.FULLWIDTH_ASCII -> context.getString(R.string.i18n_fix2_spacing_fullwidth)
        Problem.REAL_EXTRA_SPACES -> context.getString(R.string.i18n_fix2_spacing_extra_spaces)
        Problem.NORMAL_ASCII -> when (value) {
            "codex", "work", "hello world" -> context.getString(R.string.i18n_fix2_spacing_test_ok)
            else -> context.getString(R.string.i18n_fix2_spacing_ascii_ok)
        }
        Problem.OTHER -> context.getString(R.string.i18n_fix2_spacing_other)
    }
}
