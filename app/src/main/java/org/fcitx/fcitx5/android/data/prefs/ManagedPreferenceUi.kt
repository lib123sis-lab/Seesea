/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.prefs

import androidx.annotation.StringRes

/** Preference description; platform controls are created by the presentation layer. */
abstract class ManagedPreferenceUi<T>(
    val key: String,
    private val enableUiOn: (() -> Boolean)? = null,
    private val visibleUiOn: (() -> Boolean)? = null
) {
    fun isEnabled() = enableUiOn?.invoke() ?: true

    fun isVisible() = visibleUiOn?.invoke() ?: true

    class Switch(
        @StringRes val title: Int, key: String, val defaultValue: Boolean,
        @StringRes val summary: Int? = null, enableUiOn: (() -> Boolean)? = null,
        visibleUiOn: (() -> Boolean)? = null
    ) : ManagedPreferenceUi<Boolean>(key, enableUiOn, visibleUiOn)

    class StringList<T : Any>(
        @StringRes val title: Int, key: String, val defaultValue: T,
        val codec: ManagedPreference.StringLikeCodec<T>, val entryValues: List<T>,
        @StringRes val entryLabels: List<Int>, enableUiOn: (() -> Boolean)? = null,
        visibleUiOn: (() -> Boolean)? = null
    ) : ManagedPreferenceUi<T>(key, enableUiOn, visibleUiOn)

    class EditTextInt(
        @StringRes val title: Int, key: String, val defaultValue: Int,
        val min: Int, val max: Int, val unit: String = "", enableUiOn: (() -> Boolean)? = null,
        visibleUiOn: (() -> Boolean)? = null
    ) : ManagedPreferenceUi<Int>(key, enableUiOn, visibleUiOn)

    class SeekBarInt(
        @StringRes val title: Int, key: String, val defaultValue: Int,
        val min: Int, val max: Int, val unit: String = "", val step: Int = 1,
        @StringRes val defaultLabel: Int? = null, enableUiOn: (() -> Boolean)? = null,
        visibleUiOn: (() -> Boolean)? = null
    ) : ManagedPreferenceUi<Int>(key, enableUiOn, visibleUiOn)

    class TwinSeekBarInt(
        @StringRes val title: Int, @StringRes val label: Int, key: String,
        val defaultValue: Int, @StringRes val secondaryLabel: Int, val secondaryKey: String,
        val secondaryDefaultValue: Int, val min: Int, val max: Int, val unit: String = "",
        val step: Int = 1, @StringRes val defaultLabel: Int? = null,
        enableUiOn: (() -> Boolean)? = null, visibleUiOn: (() -> Boolean)? = null
    ) : ManagedPreferenceUi<Int>(key, enableUiOn, visibleUiOn)
}
