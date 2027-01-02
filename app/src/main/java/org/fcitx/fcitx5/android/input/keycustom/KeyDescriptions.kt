// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keycustom

import android.content.Context
import android.text.TextUtils
import androidx.core.os.ConfigurationCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyCommands
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.data.keycustom.KeySlot
import org.fcitx.fcitx5.android.utils.withAppLocale

/** Keep the native name (including speech spans) and announce only the configured gestures. */
internal object KeyDescriptions {
    fun describe(
        context: Context, key: KeyRef, native: CharSequence?, rules: Map<KeyGesture, KeyBinding>
    ): CharSequence? {
        if (rules.isEmpty()) return native
        val name = native?.takeIf { it.isNotBlank() } ?: KeyCatalog.label(context, key)
        return TextUtils.concat(name, gestureSuffix(context, key, rules))
    }

    /** The candidate strip can reuse this part without retaining any candidate text. */
    fun gestureSuffix(context: Context, key: KeyRef, rules: Map<KeyGesture, KeyBinding>): String {
        if (rules.isEmpty()) return ""
        val ctx = context.withAppLocale()
        val chinese = ConfigurationCompat.getLocales(ctx.resources.configuration)[0]?.language == "zh"
        val result = StringBuilder()
        fun append(gesture: KeyGesture) {
            val binding = rules[gesture] ?: return
            if (binding == KeyBinding.Off) return
            val action = KeyCatalog.describe(ctx, KeySlot(key, gesture), binding)
            result.append(if (chinese) "，" else ", ").append(KeyCatalog.gesture(ctx, gesture)).append(' ')
            if (binding is KeyBinding.Tool && binding.id.startsWith(KeyCommands.MODE_PREFIX)) {
                result.append(ctx.getString(R.string.keymap_action_mode)).append(' ')
            }
            result.append(action.ifBlank { ctx.getString(R.string.keymap_empty) })
        }
        KeyGesture.entries.forEach(::append)
        rules.keys.filterIsInstance<KeyGesture.Multi>().sortedBy { it.tapCount }.forEach(::append)
        return result.toString()
    }
}
