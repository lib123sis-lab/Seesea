/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.prefs

import android.content.SharedPreferences
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore

/**
 * M-70b: maps the legacy `input-tools.mode` projection carried by a backup into the canonical
 * `language-page-keyboards` mode store.
 *
 * `language-page-keyboards` is the selected-mode owner (M-70). Restoring a backup that predates it
 * therefore has to translate the old projection instead of leaving the device-local choice in place.
 * The write still goes through [KeyboardModeStore], so the compatibility projection is updated by
 * the same single writer as every other mode change.
 */
object LegacyInputModeRestore {
    const val INPUT_TOOLS = "input-tools"
    const val LEGACY_MODE = "mode"
    const val LEGACY_NINE_KEY = "nine-key"

    /**
     * @property legacyModeName the old projection (`PINYIN` / `HANDWRITING` / `ENGLISH`)
     * @property legacyNineKey the old `nine-key` flag; old archives may omit it
     */
    data class Plan internal constructor(
        val modeId: String,
        val legacyModeName: String,
        val legacyNineKey: Boolean,
    ) {
        val mode: KeyboardMode get() = requireNotNull(KeyboardMode.of(modeId))
    }

    /**
     * Converts a decoded `input-tools` preference store into a restore plan.
     * Returns null when the archive predates the mode projection or has no usable value.
     *
     * A `PINYIN` archive without `nine-key` uses the 26-key variant: old exports did not carry
     * the flag, and defaulting to the nine-key layout would change more than the projection did.
     */
    fun plan(inputTools: Map<String, Any>): Plan? {
        val name = inputTools[LEGACY_MODE] as? String ?: return null
        val nineKey = inputTools[LEGACY_NINE_KEY] as? Boolean ?: false
        val mode = when (name) {
            "PINYIN" -> if (nineKey) KeyboardMode.Pinyin9 else KeyboardMode.Pinyin26
            "HANDWRITING" -> KeyboardMode.Handwriting
            "ENGLISH" -> KeyboardMode.English
            else -> throw IllegalArgumentException("备份包含未知的输入模式")
        }
        return Plan(mode.id, name, nineKey)
    }

    /**
     * Applies a plan to the real stores. The target mode is added to the enabled list when the
     * local device had removed it, otherwise `select()` would reject the restored mode and the
     * backup would silently keep the device-local keyboard.
     *
     * @return true only when the mode store and the legacy projection read back the restored mode.
     */
    fun apply(modePrefs: SharedPreferences, inputTools: SharedPreferences, plan: Plan): Boolean {
        val store = KeyboardModeStore(
            prefs = modePrefs,
            legacyNineKey = { null },
            legacyProjection = { selected ->
                inputTools.edit()
                    .putString(LEGACY_MODE, selected.imeModeName)
                    .putBoolean(LEGACY_NINE_KEY, selected == KeyboardMode.Pinyin9)
                    .apply()
            },
        )
        val before = store.snapshot()
        if (plan.modeId !in before.enabledIds) {
            store.setEnabled((before.enabledIds + plan.modeId).distinct())
        }
        if (!store.select(plan.modeId)) return false
        val selected = store.snapshot().selected
        return selected.id == plan.modeId &&
            inputTools.getString(LEGACY_MODE, null) == selected.imeModeName &&
            inputTools.getBoolean(LEGACY_NINE_KEY, false) == (selected == KeyboardMode.Pinyin9)
    }
}
