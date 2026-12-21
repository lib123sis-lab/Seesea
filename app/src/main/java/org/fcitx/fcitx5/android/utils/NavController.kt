/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.utils

import androidx.navigation.NavController
import androidx.navigation.navOptions
import org.fcitx.fcitx5.android.R

// Home sections and the licenses page share the longer entrance. Navigation remains synchronous.
internal val sectionEntryMotion = navOptions {
    anim {
        enter = R.animator.settings_home_enter
        popEnter = R.animator.settings_return
    }
}

internal val settingsMotion = navOptions {
    anim {
        enter = R.animator.settings_enter
        popEnter = R.animator.settings_return
    }
}

fun <T : Any> NavController.navigateWithAnim(route: T) {
    navigate(route, settingsMotion)
}
