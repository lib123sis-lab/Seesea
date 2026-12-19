// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.picker

/** Fixed digit keys remain available even with a dismissal saved by an older version. */
internal object PickerKeyPolicy {
    fun isDigit(label: String): Boolean =
        label.length == 1 && (label[0] in '0'..'9' || label[0] in '０'..'９')

    fun visible(items: List<String>, hidden: Set<String>): List<String> =
        if (hidden.isEmpty()) items else items.filterNot { it in hidden && !isDigit(it) }
}
