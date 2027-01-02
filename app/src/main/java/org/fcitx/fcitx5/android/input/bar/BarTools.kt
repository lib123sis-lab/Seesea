// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

import android.content.Context
import org.fcitx.fcitx5.android.data.keyboard.ToolbarLayout
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.importedLayout
import org.fcitx.fcitx5.android.input.toolbar.ToolbarPreferences

internal fun Theme.barTools(context: Context) =
    orderBarTools(ToolbarPreferences.visibleMain(context), importedLayout()?.tools.orEmpty())

/** A skin can reorder visible tools without changing panel membership, visibility or gestures. */
internal fun orderBarTools(visible: List<String>, preferred: List<String>): List<String> {
    if (preferred.isEmpty()) return visible
    return ToolbarLayout.ordered(preferred.filter { it in ToolbarLayout.TOOLS }, visible)
}
