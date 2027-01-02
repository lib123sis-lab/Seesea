/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.utils

import androidx.navigation.NavController
import androidx.navigation.navOptions
import org.fcitx.fcitx5.android.R

private fun pageMotion(enterAnimation: Int) = navOptions {
    anim {
        enter = enterAnimation
        popEnter = R.animator.settings_return
    }
}

internal val sectionEntryMotion = pageMotion(R.animator.settings_home_enter)
internal val settingsMotion = pageMotion(R.animator.settings_enter)

fun <T : Any> NavController.navigateWithAnim(route: T) {
    navigate(route, settingsMotion)
}
