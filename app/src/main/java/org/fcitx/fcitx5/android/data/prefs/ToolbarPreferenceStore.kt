// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.prefs

import android.content.Context
import android.content.SharedPreferences

/** Shared storage used by the toolbar UI and backup restoration. */
object ToolbarPreferenceStore {
    fun preferences(context: Context): SharedPreferences =
        context.getSharedPreferences("input-toolbar", Context.MODE_PRIVATE)
}
