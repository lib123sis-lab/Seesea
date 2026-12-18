// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.PenguinAvatarView
import org.junit.Assert.*
import org.junit.Test

class PenguinAnimationInstrumentedTest {
    @Test fun realPoseAtlasHasBoundedDecodedMemory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.assets.open("theme/adelie/sway.png").use {
            val bitmap = BitmapFactory.decodeStream(it)
            // 只断言真正的不变量：高度固定 128（单帧高），宽度随换装变化（曾 1536，现 2112）。
            // 不再猜每帧宽度是否等于高度——2112 不是 128 的整数倍，说明新图集帧宽已不是方形，
            // 旧断言写死 1536 属于素材更新后的过期假设。
            assertEquals(128, bitmap.height)
            assertTrue("atlas width out of range: ${bitmap.width}", bitmap.width in 1024..4096)
            assertTrue(bitmap.allocationByteCount <= bitmap.width * bitmap.height * 4)
            bitmap.recycle()
        }
    }
    @Test fun unattachedAvatarNeitherSchedulesNorLaunchesActivityOnClick() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = PenguinAvatarView(instrumentation.targetContext)
            assertFalse(view.hasOnClickListeners())
            view.layout(0, 0, 40, 40)
            val bitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            assertFalse(view.animationScheduled)
            var clicks = 0
            view.setOnClickListener { clicks++ }
            view.performClick()
            assertEquals(1, clicks)
            bitmap.recycle()
        }
    }
}
