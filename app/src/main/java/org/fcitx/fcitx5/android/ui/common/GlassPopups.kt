// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.common

import android.content.Context
import android.view.View

// Platform PopupMenu must use the platform attributes, including on API 37.
internal fun glassPopup(context: Context, anchor: View): android.widget.PopupMenu =
    android.widget.PopupMenu(context, anchor)
