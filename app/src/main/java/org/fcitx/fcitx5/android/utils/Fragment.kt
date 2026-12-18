/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.utils

import androidx.fragment.app.Fragment
import androidx.navigation.NavController
import org.fcitx.fcitx5.android.R
import androidx.navigation.fragment.findNavController
import androidx.navigation.toRoute

fun <T : Any> Fragment.navigateWithAnim(route: T) {
    settingsNavigationSource()?.navigateWithAnim(route)
}

// NavController changes its entry synchronously, before FragmentManager replaces
// the outgoing view. Two taps on that view must not push two destinations.
// Bind to the entry rather than a timer so the next screen is usable immediately.
internal fun Fragment.settingsNavigationSource(): NavController? {
    val root = view ?: return null
    if (!isAdded || isStateSaved) return null
    val nav = findNavController()
    val entry = nav.currentBackStackEntry ?: return null
    val source = root.getTag(R.id.settings_navigation_source)
    if (source != null && source !== entry) return null
    if (source == null) root.setTag(R.id.settings_navigation_source, entry)
    return nav
}

inline fun <reified T : Any> Fragment.lazyRoute() = lazy {
    findNavController().getBackStackEntry<T>().toRoute<T>()
}
