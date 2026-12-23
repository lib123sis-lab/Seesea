// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CacheEvictionTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun skipInflightTransferAndModelThenRecoverAbandonedStaging() {
        val now = System.currentTimeMillis()
        val root = temp.root
        val voice = temp.newFolder("voice-pack-download-cn")
        val model = voice.resolve("model.onnx").apply { writeBytes(ByteArray(90)) }
        val image = temp.newFile("send-123-file.jpg").apply { writeBytes(ByteArray(80)) }
        val old = temp.newFile("preview.webp").apply { writeBytes(ByteArray(50)) }
        assertEquals(50L, CacheEviction.free(root, 200, true, now))
        assertFalse(old.exists())
        assertTrue(image.exists() && model.exists())
        assertEquals(170L, CacheEviction.free(root, 200, true, now + 90_000_000))
        assertTrue(voice.exists())
    }

    @Test fun updaterFilesSurviveRestartButAbandonedRangesCanExpire() {
        val dir = temp.newFolder("updates")
        val files = listOf("apk", "part", "part.resume", "rebuild").map {
            dir.resolve("target.$it").apply { writeBytes(ByteArray(9)) }
        }
        val now = System.currentTimeMillis()
        assertEquals(0L, CacheEviction.free(temp.root, 100, true, now))
        assertTrue(files.all { it.exists() })
        assertEquals(36L, CacheEviction.free(temp.root, 100, true, now + 90_000_000))
    }

    @Test fun oldestFirstStopsAtQuota() {
        val old = temp.newFile("old").apply { writeBytes(ByteArray(9)); setLastModified(1000L) }
        val keep = temp.newFile("recent").apply { writeBytes(ByteArray(3)) }
        assertEquals(9L, CacheEviction.free(temp.root, 7L, false))
        assertTrue(keep.exists() && !old.exists())
    }
}
