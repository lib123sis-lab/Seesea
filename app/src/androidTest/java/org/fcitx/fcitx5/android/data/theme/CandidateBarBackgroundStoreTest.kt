// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Exercises the real store using a unique target-owned test directory and preferences. */
class CandidateBarBackgroundStoreTest {
    @Test fun portraitSquareAndPanoramaFillTheBarEvenAfterResizing() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val bar = org.fcitx.fcitx5.android.input.bar.CandidateBarBackgroundView(instrumentation.targetContext)
            assertTrue(bar.clipToOutline)
            for ((w, h) in listOf(24 to 960, 120 to 120, 2048 to 20, 301 to 113)) {
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.MAGENTA)
                bar.setImageBitmap(bitmap)
                for ((width, height) in listOf(360 to 48, 780 to 48, 337 to 96)) {
                    bar.layout(0, 0, width, height)
                    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bar.draw(android.graphics.Canvas(output))
                    for (x in intArrayOf(0, width / 2, width - 1))
                        assertEquals("horizontal edge for ${w}x$h", Color.MAGENTA, output.getPixel(x, height / 2))
                    for (y in intArrayOf(0, height / 2, height - 1))
                        assertEquals("vertical edge for ${w}x$h", Color.MAGENTA, output.getPixel(width / 2, y))
                    output.recycle()
                }
                bar.setImageDrawable(null)
                bitmap.recycle()
            }
        }
    }

    @Test fun importedImageIsPrivateAndInvalidImportPreservesIt() {
        val context = IsolatedCandidateTestContext(InstrumentationRegistry.getInstrumentation().targetContext)
        val source = File(context.cacheDir, "synthetic-candidate-background.png")
        val invalid = File(context.cacheDir, "synthetic-invalid-background.txt")
        try {
            val bitmap = Bitmap.createBitmap(3000, 300, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.BLUE)
            assertTrue("合成图必须写成功", source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) })
            bitmap.recycle()
            CandidateBarBackgroundStore.reset(context)
            CandidateBarBackgroundStore.setBlurEnabled(context, true)
            assertTrue(CandidateBarBackgroundStore.save(context, Uri.fromFile(source), CandidateBarBackgroundStore.beginImageChange(context)))
            val revision = CandidateBarBackgroundStore.revision(context)
            assertTrue(CandidateBarBackgroundStore.hasImage(context))
            assertTrue(CandidateBarBackgroundStore.blurEnabled(context))
            val saved = requireNotNull(CandidateBarBackgroundStore.read(context))
            assertTrue(maxOf(saved.width, saved.height) <= 2048)
            saved.recycle()
            invalid.writeText("not an image")
            assertTrue(runCatching { CandidateBarBackgroundStore.save(context, Uri.fromFile(invalid), CandidateBarBackgroundStore.beginImageChange(context)) }.isFailure)
            assertEquals(revision, CandidateBarBackgroundStore.revision(context))
            requireNotNull(CandidateBarBackgroundStore.read(context)).recycle()
            val stale = CandidateBarBackgroundStore.beginImageChange(context)
            assertEquals(stale, CandidateBarBackgroundStore.restoreImageChange(context, stale))
            // A different saved process ID simulates reattachment after process recreation.
            val resumed = requireNotNull(CandidateBarBackgroundStore.restoreImageChange(context, stale.copy(process = "previous-process")))
            assertFalse(CandidateBarBackgroundStore.isCurrentImageChange(stale))
            CandidateBarBackgroundStore.reset(context)
            assertFalse(CandidateBarBackgroundStore.save(context, Uri.fromFile(source), stale))
            assertNull(CandidateBarBackgroundStore.restoreImageChange(context, resumed))
            assertFalse(CandidateBarBackgroundStore.save(context, Uri.fromFile(source), resumed))
            assertFalse(CandidateBarBackgroundStore.hasImage(context))
            assertTrue("resetting the image keeps the independent blur setting", CandidateBarBackgroundStore.blurEnabled(context))
        } finally {
            context.close()
        }
    }
}
