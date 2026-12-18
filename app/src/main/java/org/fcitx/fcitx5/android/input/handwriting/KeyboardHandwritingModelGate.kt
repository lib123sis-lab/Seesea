// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

/** The complete source was absent; no individual partial file should be opened. */
internal class KeyboardHandwritingModelMissing : Exception()

internal object KeyboardHandwritingModelGate {
    fun <T> create(ready: Boolean, load: () -> T): T {
        if (!ready) throw KeyboardHandwritingModelMissing()
        return load()
    }
}
