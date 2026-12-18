// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.IOException

class RestorePersonalWordsTest {
    @Test fun packFailureRestoresExistingOrAbsentDictionary() {
        for (original in listOf(null, "old")) {
            var stored = original
            val problem = IOException()
            val result = runCatching {
                RestorePersonalWords.apply("new", { stored }, { stored = it }) {
                    assertEquals("new", stored)
                    throw problem
                }
            }
            assertSame(problem, result.exceptionOrNull())
            assertEquals(original, stored)
        }
    }

    @Test fun failedPreferenceCommitDoesNotReplacePacks() {
        var published = false
        val problem = IOException()
        val result = runCatching {
            RestorePersonalWords.apply("new", { null }, { throw problem }) { published = true }
        }
        assertSame(problem, result.exceptionOrNull())
        assertFalse(published)
    }

    @Test fun packsOnlyDoNotTouchPersonalWords() {
        var published = 0
        RestorePersonalWords.apply(null, { error("read") }, { error("write") }) { published++ }
        assertEquals(1, published)
    }
}
