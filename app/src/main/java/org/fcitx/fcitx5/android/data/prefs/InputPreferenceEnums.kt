/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.prefs

import org.fcitx.fcitx5.android.R

/*
 * Preference value types live in the shared configuration layer so that `data/` never has to
 * import the presentation layer (`input/`) just to describe a stored setting. The former
 * `input/keyboard` declarations remain as type aliases so existing imports keep compiling.
 */

enum class LangSwitchBehavior(override val stringRes: Int) : ManagedPreferenceEnum {
    Enumerate(R.string.space_behavior_enumerate),
    ToggleActivate(R.string.space_behavior_activate),
    NextInputMethodApp(R.string.lang_switch_behavior_next_ime_app);
}

enum class SpaceLongPressBehavior(override val stringRes: Int) : ManagedPreferenceEnum {
    None(R.string.space_behavior_none),
    Enumerate(R.string.space_behavior_enumerate),
    ToggleActivate(R.string.space_behavior_activate),
    ShowPicker(R.string.space_behavior_picker);
}

enum class SwipeSymbolDirection(override val stringRes: Int) : ManagedPreferenceEnum {
    Up(R.string.swipe_up),
    Down(R.string.swipe_down),
    Disabled(R.string.disabled);

    fun checkY(totalY: Int): Boolean =
        (this != Disabled) && (totalY != 0) && ((totalY > 0) == (this == Down))
}

/**
 * Emoji skin tone stored by `symbols_default_emoji_skin_tone`.
 *
 * The modifier logic that consumes it stays in `input/popup`, but the value type has to be visible
 * to `AppPrefs`, which is why it lives here instead of next to the implementation.
 */
/** How much C3 is allowed to do: nothing, suggestions only, or bounded automatic edits. */
enum class EmojiSkinTone(val value: String, override val stringRes: Int) : ManagedPreferenceEnum {
    Default("", R.string.emoji_skin_tone_none),
    Type_1_2("🏻", R.string.emoji_skin_tone_type_1_2),
    Type_3("🏼", R.string.emoji_skin_tone_type_3),
    Type_4("🏽", R.string.emoji_skin_tone_type_4),
    Type_5("🏾", R.string.emoji_skin_tone_type_5),
    Type_6("🏿", R.string.emoji_skin_tone_type_6)
}
