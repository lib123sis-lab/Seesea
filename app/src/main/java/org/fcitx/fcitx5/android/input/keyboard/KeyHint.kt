// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.view.View
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.KeyBinding
import org.fcitx.fcitx5.android.data.keycustom.KeyCommands
import org.fcitx.fcitx5.android.input.keycustom.KeyDescriptions
import org.fcitx.fcitx5.android.data.keycustom.KeyGesture
import org.fcitx.fcitx5.android.data.keycustom.KeyRef
import org.fcitx.fcitx5.android.input.toolbar.LiftTools

/** Draw-only secondary mark. It cannot supply a primary label, size or action. */
internal data class KeyHint(val icon: Int = 0, val text: String = "", val keepNumber: Boolean = false)

internal object KeyHintPolicy {
    fun hint(key: KeyRef, rules: Map<KeyGesture, KeyBinding>): KeyHint? {
        // A swipe or repeated tap has no unambiguous position on a key. The editor and
        // accessibility description enumerate those actions without crowding the keycap.
        val nine = key.layout == "pinyin_9"
        fun mark(binding: KeyBinding?): KeyHint? = when (binding) {
            is KeyBinding.Tool -> KeyCommands.shortLabel(binding.id)?.let { KeyHint(text = it, keepNumber = nine) }
                ?: KeyHint(icon = LiftTools.icon(binding.id), keepNumber = nine)
            is KeyBinding.Text -> {
                val value = binding.value.trim()
                val glyph = KeyCustomizer.firstVisibleCluster(value)
                KeyHint(text = if (glyph.isNotEmpty() && glyph == value) glyph else "文", keepNumber = nine)
            }
            is KeyBinding.Symbols -> binding.items.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                KeyHint(text = KeyCustomizer.firstVisibleCluster(it), keepNumber = nine)
            }
            is KeyBinding.Original, KeyBinding.Off, null -> null
        }
        return mark(rules[KeyGesture.TAP]) ?: mark(rules[KeyGesture.HOLD])
    }
}

private class NativeKeyDescription(
    var name: CharSequence?, val importance: Int, val key: KeyRef, val rules: Map<KeyGesture, KeyBinding>
)

/** Return, shift and the nine-key context button change their native name during input. */
internal fun KeyView.updateNativeDescription(name: CharSequence) {
    val state = getTag(R.id.key_native_description) as? NativeKeyDescription
    if (state == null) {
        contentDescription = name
    } else if (name != state.name) {
        state.name = name
        contentDescription = KeyDescriptions.describe(context, state.key, name, state.rules)
    }
}

internal fun KeyView.bindShortcutDisplay(key: KeyRef, rules: Map<KeyGesture, KeyBinding>) {
    applyShortcutHint(KeyHintPolicy.hint(key, rules))
    val tagId = R.id.key_native_description
    val old = getTag(tagId) as? NativeKeyDescription
    if (rules.isEmpty()) {
        if (old != null) {
            contentDescription = old.name
            importantForAccessibility = old.importance
            setTag(tagId, null)
        }
        return
    }
    val native = NativeKeyDescription(if (old != null) old.name else contentDescription,
        old?.importance ?: importantForAccessibility, key, rules)
    setTag(tagId, native)
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    contentDescription = KeyDescriptions.describe(context, key, native.name, rules)
}
