// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar

/**
 * API-neutral handle for the optional system-compositor blur.
 *
 * The implementation ([SystemCandidateBlurController]) is `@RequiresApi(31)`; holding it behind
 * this interface keeps Android 11's verifier from resolving an API 31 class while loading the
 * keyboard bar, which used to crash the IME on that device the moment it was shown.
 */
internal interface BackdropController {
    fun start()
    fun stop()
    fun refresh()
}
