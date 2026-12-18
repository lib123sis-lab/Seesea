/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.utils

import android.content.Context
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.InputMethodEntry

/**
 * The engine labels its US layout "英文" regardless of the app language. Everywhere we present an
 * input method to the user, show the localized language name instead ("英语" in Simplified
 * Chinese, which stays "英文" in Traditional Chinese). Other engines keep their own display name.
 */
fun InputMethodEntry.localizedDisplayName(context: Context): String =
    if (uniqueName == "keyboard-us") context.getString(R.string.i18n_im_english) else displayName
