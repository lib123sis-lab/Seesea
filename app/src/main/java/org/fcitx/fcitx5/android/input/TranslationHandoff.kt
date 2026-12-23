// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

internal object TranslationHandoff {
    fun ownsSpan(start: Int, end: Int, cursor: Int, selectionEnd: Int,
                 raw: String, before: CharSequence?): Boolean =
        start >= 0 && raw.isNotEmpty() && end - start == raw.length &&
            cursor == end && selectionEnd == cursor && before != null && raw.contentEquals(before)
}
