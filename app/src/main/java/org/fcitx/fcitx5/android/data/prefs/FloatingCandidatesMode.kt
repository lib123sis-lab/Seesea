/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.data.prefs

import org.fcitx.fcitx5.android.R

enum class FloatingCandidatesMode(override val stringRes: Int) : ManagedPreferenceEnum {
    SystemDefault(R.string.system_default),
    InputDevice(R.string.follow_input_device),
    Disabled(R.string.disabled)
}
