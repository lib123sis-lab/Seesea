/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.common

import android.content.Context
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import com.google.android.material.snackbar.Snackbar

/**
 * UNI-5: one entry point for user-visible errors/notices.
 *
 * Preference from loudest to quietest:
 * 1. [Target.Inline] — a status line/description already in the page; always preferred when the
 *    page has one, because it survives rotation and is readable by TalkBack in context.
 * 2. [Target.Bar] — a short tip anchored to the candidate/tool bar while the IME is visible.
 * 3. Toast — last resort for one-shot settings actions with no persistent surface.
 *
 * Call sites should pass the most specific target they have; this object does not guess.
 */
object ErrorPresenter {

    sealed interface Target {
        /** Write into an existing inline status/description TextView. */
        data class Inline(val view: TextView) : Target

        /** Show a short snackbar-style tip anchored above the keyboard chrome. */
        data class Bar(val anchor: View) : Target

        /** No persistent surface available. */
        data object ToastOnly : Target
    }

    fun show(context: Context, message: CharSequence, target: Target = Target.ToastOnly) {
        when (target) {
            is Target.Inline -> {
                target.view.text = message
                target.view.isVisible = true
            }

            is Target.Bar -> {
                Snackbar.make(target.anchor, message, Snackbar.LENGTH_LONG)
                    .setAnchorView(target.anchor)
                    .show()
            }

            Target.ToastOnly -> toast(context, message, long = true)
        }
    }

    fun show(context: Context, @StringRes message: Int, target: Target = Target.ToastOnly) {
        show(context, context.getString(message), target)
    }

    fun toast(context: Context, message: CharSequence, long: Boolean = false) {
        Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    fun toast(context: Context, @StringRes message: Int, long: Boolean = false) {
        toast(context, context.getString(message), long)
    }
}
