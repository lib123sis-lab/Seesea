/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.floating

import org.fcitx.fcitx5.android.data.theme.*
import android.content.Context
import android.widget.TextView
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.candidates.CandidateLabel
import org.fcitx.fcitx5.android.input.keyboard.KeyboardTypeface
import org.fcitx.fcitx5.android.ui.common.candidateActionMenu
import org.fcitx.fcitx5.android.ui.common.candidateSurfaceDrawable
import splitties.views.dsl.core.Ui

class LabeledCandidateItemUi(
    override val ctx: Context,
    val theme: Theme,
    setupTextView: TextView.() -> Unit
) : Ui {

    private var lastCandidate: Pair<FcitxEvent.Candidate, Boolean>? = null

    private val label = CandidateLabel(ctx).apply {
        setupTextView(this)
        KeyboardTypeface.apply(this)
        theme.bind(this) { view, palette ->
            view.background = candidateSurfaceDrawable(palette)
        }
        // UNI-1: the floating window gets the same long-press affordance as the strip and
        // expanded grid, through the shared candidate menu shell.
        setOnLongClickListener {
            lastCandidate?.first?.text?.let { candidate -> candidateActionMenu(ctx, this, candidate) }
            true
        }
    }

    override val root: TextView = label

    private var labelFg = 0
    private var fg = 0
    private var altFg = 0

    init {
        // The active palette is mutable. Recompute contrast on palette changes, not each keystroke.
        theme.bind(this) { ui, palette ->
            ui.labelFg = FloatingContrast.readableOn(palette, palette.candidateLabelColor)
            ui.fg = org.fcitx.fcitx5.android.data.theme.ThemeManager.prefs.fontInk(
                FloatingContrast.readableOn(palette, palette.candidateTextColor))
            ui.altFg = FloatingContrast.readableOn(palette, palette.candidateCommentColor)
            ui.lastCandidate?.let { ui.update(it.first, it.second) }
        }
    }

    fun update(candidate: FcitxEvent.Candidate, active: Boolean) {
        lastCandidate = candidate to active
        label.annotateRange(candidate.label.length, candidate.label.length + candidate.text.length)
        label.setTextColor(fg)
        root.text = buildSpannedString {
            color(labelFg) { append(candidate.label) }
            color(fg) { append(candidate.text) }
            if (candidate.comment.isNotBlank()) {
                append(" ")
                color(altFg) { append(candidate.comment) }
            }
        }
        root.isSelected = active
    }
}
