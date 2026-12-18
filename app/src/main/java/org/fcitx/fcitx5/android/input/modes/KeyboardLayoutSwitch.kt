/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.modes

/**
 * Pure, View-free logic for the 「输入法」popup's keyboard-layout row.
 *
 * The popup lists 26-key / nine-key; the controller only has to render labels and forward the tap.
 * Keeping persistence + layout-switch ordering here makes the behaviour JVM-testable without a
 * dialog: the pref must be written *before* `switchLayout` runs (otherwise a session change during
 * the switch leaves the old layout behind).
 */
internal enum class KeyboardLayoutChoice(val nineKey: Boolean) {
    KEY_26(false),
    KEY_9(true);

    companion object {
        fun fromNineKey(nineKey: Boolean): KeyboardLayoutChoice =
            if (nineKey) KEY_9 else KEY_26

        /** Index used by the two-option dialog: 0 = 26-key, 1 = nine-key. */
        fun fromOptionIndex(index: Int): KeyboardLayoutChoice? = when (index) {
            0 -> KEY_26
            1 -> KEY_9
            else -> null
        }
    }
}

internal object KeyboardLayoutSwitch {

    /** Maps the persisted `nine-key` flag to the option that must be checked. */
    fun current(nineKey: Boolean): KeyboardLayoutChoice = KeyboardLayoutChoice.fromNineKey(nineKey)

    /** Tapping the already-active layout must not persist or reload the keyboard. */
    fun isNoOp(currentNineKey: Boolean, target: KeyboardLayoutChoice): Boolean =
        currentNineKey == target.nineKey

    /**
     * Applies one layout selection in the required order:
     * 1. write the persisted pref (and the AppPrefs mirror the keyboard window reads);
     * 2. switch the active keyboard layout immediately.
     *
     * The two callbacks are injected so the JVM test can record the order; the controller
     * passes its real `KeyboardModeStore.select` + `AppPrefs...` + eager `switchLayout` block
     * (M-70: one writer for selectedId, no second `input-tools` write).
     */
    fun apply(
        target: KeyboardLayoutChoice,
        writePreference: (Boolean) -> Unit,
        switchLayout: () -> Unit,
    ) {
        writePreference(target.nineKey)
        switchLayout()
    }
}
