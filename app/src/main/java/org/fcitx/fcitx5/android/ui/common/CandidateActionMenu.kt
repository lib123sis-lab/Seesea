// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
package org.fcitx.fcitx5.android.ui.common

import android.content.ClipData
import android.content.Context
import android.view.View
import android.widget.PopupMenu
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import org.fcitx.fcitx5.android.data.clipboard.ClipboardGuard
import kotlinx.coroutines.asExecutor
import splitties.resources.styledColor

/**
 * Shared shell for the long-press candidate actions.
 *
 * The horizontal strip, the expanded grid and any future candidate surface should build their
 * menu here so the header styling, the copy action and the platform menu theme stay in sync.
 * Callers append only the actions they can actually perform (forget word, engine actions, ...).
 * [includeCopy] is false when the caller routes "copy" to its own second-level popup (G64).
 */
fun candidateActionMenu(
    context: Context,
    anchor: View,
    candidate: String,
    includeCopy: Boolean = true,
): PopupMenu =
    glassPopup(context, anchor).apply {
        val header = menu.add(
            buildSpannedString {
                bold {
                    color(context.styledColor(android.R.attr.colorAccent)) {
                        append(candidate)
                    }
                }
            }
        ).apply { isEnabled = false }
        if (candidate.length in 1..6 && candidate.all { it in '\u4e00'..'\u9fff' }) {
            // The pronunciation table may still be cold on the first long press.
            val title = header.title
            kotlinx.coroutines.Dispatchers.IO.asExecutor().execute {
                val reading = org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin.annotate(candidate)
                if (!reading.isNullOrEmpty()) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (anchor.isAttachedToWindow) header.title = android.text.TextUtils.concat(title, "  ", reading)
                    }
                }
            }
        }
        if (includeCopy) {
            menu.add(context.getString(android.R.string.copy)).setOnMenuItemClickListener {
                CandidateClipboard.copy(context, candidate)
                true
            }
        }
    }

internal object CandidateClipboard {
    fun copy(context: Context, text: String) {
        ClipboardGuard.setPrimaryClip(context, ClipData.newPlainText("candidate", text))
    }
}
