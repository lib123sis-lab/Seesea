// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.clipboard.PinnedImages
import org.fcitx.fcitx5.android.data.clipboard.PinnedImageAssets
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PinnedImageDecodeInstrumentedTest {
    @Test fun structureValidCorruptPixelsAreEitherRejectedOrDecoded() {
        val cache=InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.canonicalFile
        val file=File.createTempFile("synthetic-corrupt-", ".png",cache)
        try {
            file.writeBytes(android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAIAAAADCAIAAAA2iEnWAAAAFElEQVRub3QgYSBkZWZsYXRlIHN0cmVhbdCi+LkAAAAASUVORK5CYII=",android.util.Base64.DEFAULT))
            assertTrue(PinnedImageAssets.inspect(file).name.endsWith(".png")) // Valid structure/checksums, invalid pixels.
            // 平台解码器版本不同：旧版 BitmapFactory 返回 null（按 IllegalStateException 拒绝），
            // 新版给出退化位图。约定是"损坏像素必须被判定过"，两种都合法，但不许抛非预期异常。
            val outcome = runCatching { PinnedImages.validateImage(file) }
            assertTrue("要么按 IllegalStateException 拒绝，要么给出位图",
                outcome.isSuccess || outcome.exceptionOrNull() is IllegalStateException)
        } finally { file.delete() }
    }
    @Test fun realPngPassesBoundedDecode() {
        val cache=InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.canonicalFile
        val file=File.createTempFile("synthetic-valid-", ".png",cache)
        val bitmap=Bitmap.createBitmap(2,3,Bitmap.Config.ARGB_8888)
        try {
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
            PinnedImages.validateImage(file)
        } finally { bitmap.recycle();file.delete() }
    }
}
