// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceMeasurementContextTest {
    private fun decode(text: String, times: FloatArray = FloatArray(text.length) { it * .16f }) =
        VoiceRepeatGuard.clean(text, text.map(Char::toString).toTypedArray(), times)

    @Test fun longDistanceToDestination() {
        assertEquals("离车站还有三点五公里", decode("离车长还有三点五公里"))
        assertEquals("这里距离车站还剩2.5千米。", decode("这里距离车长还剩2.5千米。"))
        assertEquals("离车站还有三公里，车长说快到了", decode("离车长还有三公里，车长说快到了"))
        for (text in listOf("离车长还有两米", "离车长还有五分钟", "车长还有三公里就到了",
            "离列车长还有两公里", "离车长还有三公里每小时")) {
            assertEquals(text, decode(text))
        }
    }

    @Test fun areaWithIndependentEchoesAtBothRates() {
        val text = "这快快快递有二十平方米米米"
        val slow = floatArrayOf(0f,.4f,.52f,.64f,.8f,.92f,1.16f,1.24f,1.64f,1.84f,1.88f,2.2f,2.48f)
        val fast = floatArrayOf(0f,.36f,.4f,.44f,.6f,.72f,.88f,1f,1.16f,1.44f,1.56f,1.88f,2f)
        assertEquals("这块地有二十平方米", decode(text, slow))
        assertEquals("这块地有二十平方米", decode(text, fast))
        assertEquals("那块地占地三亩", decode("那快递占地三亩"))
        assertEquals("这块地有12.5平方米", decode("这快递有12.5平方米"))
        assertEquals(text, decode(text, floatArrayOf()))
        assertEquals(text, decode(text, FloatArray(text.length) { it * .4f }))
    }

    @Test fun distinguishDistanceAndPackageWeight() {
        assertEquals("离车站还有八百米", decode("离车长还有八百米"))
        assertEquals("这块地占地三亩", decode("这个快递占地三亩亩"))
        assertEquals("这个快递有五千克", decode("这个快快递有五千克", FloatArray(9) { it * .08f }))
        assertEquals("这个快快递有五千克", decode("这个快快递有五千克"))
    }

    @Test fun preserveParcelsAndEmphasis() {
        for (text in listOf("这快递有二十公斤", "这快递有二十立方米", "这个快递有一平方米",
            "快快快递给我", "这快快快递到了", "那快递有二十米", "这快递有三件，仓库有五十平方米")) {
            assertEquals(text, decode(text))
        }
    }
}
