// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class InkCentroidsTest {
    @Test fun supplementPreservesLeaders() {
        val base = listOf("甲","乙","丙","丁","戊")
        assertEquals(base.take(4) + "𠮷" + "戊",
            HandwritingFusion.supplement(base, listOf("乙", "𠮷", "𠮷")) { it })
    }

    @Test(expected = IOException::class)
    fun rejectTruncatedModel() {
        InkCentroids(byteArrayOf(83,73,78,49,0,0,0,1).inputStream())
    }

    @Test fun packagedUnicodeAndFeatureParity() {
        val model = InkCentroids(File("src/main/assets/handwriting/ink-centroids.bin").inputStream())
        // 16x16 LXGW WenKai fixture for U+20BB7, no personal traces.
        val x = "00000000000004bb410000000000000000000000000000bd710000000000000000000000000000bc6e0001080f000000000053747f8c98e6d6c2cddee32300000000267a716355d08c32261a0e01000000000000000000bc680000000000000009080c0f131c28c88d4b56626e7c9e4798dce3e3e1dacfc5baada195897d70470410080504030201000000000000000000000a642b2d38434e5b657048000000000002d9ddc1b7aea59c93c0d1000000000000bb6f0000000000008fa30000000000009f84000000000000b57700000000000087ac373d43494f57e16100000000000082edb7b3afaba7a39f6a000000000000428b0000000000000000000000".chunked(2).map { it.toInt(16) }
        val features = FloatArray(256) { kotlin.math.sqrt(x[it].toFloat() / x.sum()) }
        assertEquals("𠮷", model.classify(features) {}.first())
        assertTrue(model.rank(emptyList()) {}.isEmpty())
        assertTrue(model.rank(listOf(arrayOf(floatArrayOf(0f,0f),floatArrayOf(Float.NaN,1f)))) {}.isEmpty())
    }
}
