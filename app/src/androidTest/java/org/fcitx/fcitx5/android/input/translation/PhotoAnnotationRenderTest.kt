// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PhotoAnnotationRenderTest {
    @Test fun sourcePixelsSurviveInlineAndMarginPlacement() {
        for (dense in listOf(false, true)) {
            val file = File.createTempFile("translated-", ".png")
            val w = if (dense) 300 else 600
            val h = if (dense) 80 else 260
            val source = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                source.eraseColor(Color.WHITE)
                for (x in 16..283) for (y in 10..69) source.setPixel(x, y, Color.BLUE)
                val area = PhotoText.Read(PhotoText.Line(150f, 40f, 270f, 62f, 0f), "Departures")
                val rendered = PhotoImage.annotate(source, listOf(area), listOf("出发大厅"))
                assertNotSame(source, rendered)
                assertEquals(Color.WHITE, source.getPixel(295,40))
                PhotoImage.save(rendered, file)
                rendered.recycle()
                val result = requireNotNull(BitmapFactory.decodeFile(file.path))
                try {
                    assertEquals(dense, result.width > w)
                    for (x in 16..283) for (y in 10..69) assertEquals(Color.BLUE, result.getPixel(x, y))
                    assertTrue((286 until result.width).any { result.getPixel(it, 40) != Color.WHITE })
                } finally {
                    result.recycle()
                }
            } finally {
                source.recycle()
                file.delete()
            }
        }
    }
}
