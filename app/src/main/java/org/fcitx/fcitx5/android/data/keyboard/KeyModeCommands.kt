// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keyboard

import android.content.Context
import org.fcitx.fcitx5.android.data.keyboard.SeeseaKeyboard
import org.fcitx.fcitx5.android.utils.localizedResources

/** Bindings store the picker ID, independent of the app language and keyboard order. */
internal object KeyModeCommands {
    fun enabled(context: Context): Map<String, String> {
        val strings = context.localizedResources()
        return KeyboardModeStore.of(context).snapshot().enabledIds
            .mapNotNull(SeeseaKeyboard::ofId)
            .associate { it.id to strings.getString(it.labelRes) }
    }

    // A removed keyboard can be added again. Keep its binding readable and restorable.
    fun label(context: Context, id: String): String? =
        SeeseaKeyboard.ofId(id)?.let { context.localizedResources().getString(it.labelRes) }

    fun valid(id: String): Boolean = KeyboardMode.of(id) != null && SeeseaKeyboard.ofId(id) != null
}
