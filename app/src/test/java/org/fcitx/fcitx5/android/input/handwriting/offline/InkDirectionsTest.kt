// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class InkDirectionsTest {
    @Test fun supplementalAssetsMatchTrainingOutput() {
        val dir = File("src/main/assets/handwriting")
        fun verify(name: String, hash: String) {
            val bytes = File(dir, name).readBytes()
            assertEquals(hash, MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
        }
        verify("rare-shape.bin", "b51ec8fc7263f15ad03af9e48fabcce4e62141bdc6e9ad06192cc4f24ed3be15")
        verify("ink-pairs.bin", "4d06ac36cb5393826341a3cc6d558f6cfd4449baf400719516fbff162794a160")
        assertEquals(102514, RareGlyphShapes(File(dir, "rare-shape.bin").inputStream()).size())
    }

    @Test fun checkedAssetHandlesSparseStrokesAtDifferentScales() {
        val asset = File("src/main/assets/handwriting/directional.bin")
        val sha = MessageDigest.getInstance("SHA-256").digest(asset.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals("d4585f11322fc36034d1e884fa21277a46cca22011f87791134e91f3b30d1844", sha)
        val model = InkDirections(asset.inputStream())
        assertNull(model.rank(emptyList()) {})
        assertNull(model.rank(listOf(arrayOf(floatArrayOf(0f, Float.NaN)))) {})
        fun stroke(x: Int, y: Int, a: Int, b: Int, scale: Float, n: Int) =
            Array(n + 1) { k -> floatArrayOf(scale*(x+(a-x)*k.toFloat()/n), scale*(y+(b-y)*k.toFloat()/n)) }
        fun rank(scale: Float, steps: Int): InkDirections.Match = model.rank(listOf(
            stroke(0,0,0,100,scale,steps), stroke(0,0,100,0,scale,steps),
            stroke(100,0,100,100,scale,steps), stroke(0,50,100,50,scale,steps),
            stroke(50,0,50,100,scale,steps), stroke(0,100,100,100,scale,steps)), {}, listOf("𠮷"))
        val reference = rank(1f, 1)
        assertEquals("𠮷", reference.outside)
        assertEquals(reference.words, rank(6f, 1).words)
        assertEquals(reference.words.first(), rank(3f, 30).words.first())
        val top = HandwritingFusion.Fused("田", 0f, 1f, .45f, .45f)
        val image = HandwritingFusion.Image("田", .96f)
        assertEquals(top, HandwritingFusion.withDirections(listOf(top), reference, listOf(image)).first())
    }
}
