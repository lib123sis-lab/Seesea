// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.core

/**
 * ARC-2: the small surface keyboard code needs from the engine. Production binds it to [FcitxAPI],
 * tests bind it to an in-memory fake, so candidate/commit flows can be exercised without libime.
 */
interface FcitxGateway {
    suspend fun reset()
    suspend fun select(index: Int): Boolean
    suspend fun candidates(offset: Int, limit: Int): Array<String>
}

