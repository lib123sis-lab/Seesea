// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.common

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager

private fun popupContext(context: Context): Context =
    if (ThemeManager.glassActive) ContextThemeWrapper(context, R.style.ThemeOverlay_Fcitx_GlassPopup) else context

// The framework PopupMenu inflates its row layout with platform theme attributes only, so the
// Material3 overlay leaves some of them unresolved (getColorStateList throws on API 37). Keep the
// glass overlay for the AppCompat menu, which resolves its own attributes, and use the plain
// context for the framework one so long-press menus never fail to inflate.
internal fun glassPopup(context: Context, anchor: View): android.widget.PopupMenu =
    android.widget.PopupMenu(context, anchor)

internal fun glassCompatPopup(context: Context, anchor: View): androidx.appcompat.widget.PopupMenu =
    androidx.appcompat.widget.PopupMenu(popupContext(context), anchor)
