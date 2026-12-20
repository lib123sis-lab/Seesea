// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

internal class TransferHistoryPage<T>(entries: List<T>, requested: Int) {
    private val size = 5
    val count = (entries.size + size - 1) / size
    val index = requested.coerceIn(0, (count - 1).coerceAtLeast(0))
    val items = entries.drop(index * size).take(size)
}
