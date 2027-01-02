// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R

internal enum class RestoreGroup(@StringRes val label: Int) {
    KEYBOARD(R.string.restore_group_keyboard),
    APPEARANCE(R.string.restore_group_appearance),
    SETTINGS(R.string.restore_group_settings),
    DICTIONARY(R.string.restore_group_dictionary),
    LEARNING(R.string.restore_group_learning),
    PINNED(R.string.restore_group_pinned)
}

internal enum class RestoreAction(val group: RestoreGroup) {
    KEYBOARD(RestoreGroup.KEYBOARD),
    CUSTOM_KEYS(RestoreGroup.KEYBOARD),
    TOOLBAR(RestoreGroup.KEYBOARD),
    APPEARANCE(RestoreGroup.APPEARANCE),
    APPLICATION(RestoreGroup.SETTINGS),
    CLIPBOARD(RestoreGroup.SETTINGS),
    DICTIONARY(RestoreGroup.DICTIONARY),
    PACKS(RestoreGroup.DICTIONARY),
    FILES(RestoreGroup.DICTIONARY),
    LEARNING(RestoreGroup.LEARNING),
    LEARNING_RECORDS(RestoreGroup.LEARNING),
    TELEMETRY(RestoreGroup.LEARNING),
    PINS(RestoreGroup.PINNED),
    IMAGES(RestoreGroup.PINNED)
}

internal fun restoreChoices(available: Set<RestoreAction>): List<RestoreGroup> =
    RestoreGroup.entries.filter { group -> available.any { it.group == group } }

// Never infer sibling modules from the group. An automatic backup can omit imported packs.
internal fun selectedActions(
    available: Set<RestoreAction>,
    choices: List<RestoreGroup>,
    checked: BooleanArray
): Set<RestoreAction> {
    require(choices.size == checked.size)
    val selected = choices.filterIndexed { index, _ -> checked[index] }
    return available.filterTo(mutableSetOf()) { it.group in selected }
}
