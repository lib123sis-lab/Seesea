// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.CharacterActionPolicy.Action
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AccessoryAtlasTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun actionAssetsResolveOnCaseSensitiveAndroid() {
        for (action in Action.entries) {
            action.pose?.let { name ->
                val root = "theme/ext"
                assertTrue(name, listOf("v1/nankanhai/poses", "v2/nankanhai/states").any {
                    context.assets.list("$root/$it")?.contains("$name.webp") == true
                })
            }
        }
    }

    @Test fun sixToolsHaveDistinctFramesAndStableBounds() {
        val tools = listOf(Action.TYPING, Action.WRITING, Action.READING, Action.CALCULATING,
            Action.TRANSLATING, Action.LISTENING)
        val identities = mutableSetOf<Int>()
        for (tool in tools) {
            val ready = CountDownLatch(1)
            CharacterExtensionAssets.preload(context, 1, listOf(tool)) { ready.countDown() }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            val sheet = requireNotNull(CharacterExtensionAssets.animation(context, 1, tool)) { tool.name }
            assertEquals(8, sheet.frames.size)
            val pixels = IntArray(256 * 256)
            val hashes = sheet.frames.map { frame ->
                val r = frame.rect
                sheet.bitmap.getPixels(pixels, 0, 256, r.left, r.top, 256, 256)
                assertEquals(0, pixels[0] ushr 24)
                assertTrue(pixels.count { it ushr 24 > 128 } > 12000)
                pixels.contentHashCode()
            }
            assertTrue(tool.name, hashes.toSet().size >= 4)
            assertTrue(identities.add(hashes.first()))
            val bounds = sheet.frames.map { ArtworkBounds.of(sheet.bitmap, it.rect).height() }
            assertTrue(bounds.max() - bounds.min() <= 2)
        }
    }
}
