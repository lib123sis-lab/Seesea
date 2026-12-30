// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import org.junit.Assert.*
import org.junit.Test

class UpdateSpaceTest {
    @Test fun accountsForPartialAndSparseDownloads() {
        assertTrue(UpdateSpace.canRebuild(110, 100, 20, 10))
        assertFalse(UpdateSpace.canRebuild(109, 100, 20, 10))
        assertFalse(UpdateSpace.canRebuild(110, 100, 20, 0))
        assertFalse(UpdateSpace.canRebuild(99, 100, 20, 500))
        assertFalse(UpdateSpace.canRebuild(Long.MAX_VALUE, Long.MAX_VALUE - 1, 2, 0))
    }
}
