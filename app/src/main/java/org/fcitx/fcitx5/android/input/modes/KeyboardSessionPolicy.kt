// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.modes

import android.view.inputmethod.EditorInfo
import org.fcitx.fcitx5.android.core.CapabilityFlag
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeSnapshot

/** The US engine also backs direct alphabets and secure ASCII input. Neither enables English. */
internal data class KeyboardSessionPolicy(
    val selected: KeyboardMode = KeyboardMode.Pinyin26,
    val englishEnabled: Boolean = false,
    val asciiOnly: Boolean = false,
) {
    val engine: String get() = when {
        asciiOnly || selected.direct || (selected == KeyboardMode.English && englishEnabled) -> "keyboard-us"
        selected.profile != null -> "shuangpin"
        else -> "pinyin"
    }

    val acceptsUsEngine: Boolean get() = englishEnabled || asciiOnly || selected.direct

    /** A late English request cannot claim the engine now used by e.g. Wubi. */
    fun ownsUsLayout(id: String, asciiRequest: Boolean): Boolean =
        asciiRequest == asciiOnly && (asciiOnly || (id == selected.id && engine == "keyboard-us"))

    // Android's empty subtype also resolves to keyboard-us. It is not an explicit
    // request for any of the other layouts sharing this engine.
    fun acceptsSubtype(name: String): Boolean =
        if (name == "keyboard-us") englishEnabled else !asciiOnly

    // Only for the native engine. Its Password flag bypasses composition even
    // when editor-controlled spell checking is disabled. Do not change the
    // host's password classification or the flags delivered to the UI.
    fun engineFlags(base: CapabilityFlags, imeOptions: Int): CapabilityFlags =
        if (!englishEnabled && imeOptions and EditorInfo.IME_FLAG_FORCE_ASCII != 0)
            CapabilityFlags(base.flags or CapabilityFlag.Password.flag)
        else base

    companion object {
        fun from(state: KeyboardModeSnapshot, password: Boolean, imeOptions: Int) = KeyboardSessionPolicy(
            selected = state.selected,
            englishEnabled = KeyboardMode.English.id in state.enabledIds,
            asciiOnly = password || imeOptions and EditorInfo.IME_FLAG_FORCE_ASCII != 0,
        )
    }
}
