// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.input.handwriting.offline.NeuralModel
import org.fcitx.fcitx5.android.input.handwriting.offline.InkLayout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
/** Real bundled ORT+Android Canvas. Compiled only until a target device runs this test. */
class AutomaticTextInstrumentedTest {
 @Test fun assembledReferencePhrasesUseRealVariableWidthModelWithoutModeSelection() {
  val instrumentation=InstrumentationRegistry.getInstrumentation()
  val fixtures=JSONObject(instrumentation.context.assets.open("handwriting-phrase-fixtures.json").bufferedReader().use { it.readText() }).getJSONArray("samples")
  NeuralModel(instrumentation.targetContext).use { model ->
   for(i in 0 until fixtures.length()) {
    val sample=fixtures.getJSONObject(i);val raw=sample.getJSONArray("strokes")
    val strokes=(0 until raw.length()).map { s ->
     val stroke=raw.getJSONArray(s)
     Array(stroke.length()) { p -> val point=stroke.getJSONArray(p);floatArrayOf(point.getDouble(0).toFloat(),point.getDouble(1).toFloat()) }
    }
    assertTrue(InkLayout.analyze(strokes).multi)
    val replay=model.recognizeFused(strokes,true,null)
    assertTrue("Stroke retry displaced a phrase",replay.track.isEmpty())
    val fusedImage=requireNotNull(replay.image)
    assertTrue("Fused image lost phrase",fusedImage.candidates.any { it.text==sample.getString("text") })
    val result=model.recognize(strokes,true)
    assertTrue("Reference phrase absent: ${sample.getString("text")}",result.candidates.any { it.text==sample.getString("text") })
    assertTrue(result.candidates.size<=5)
    assertTrue(result.views>=2)
   }
  }
 }
 @Test fun horizontalGlyphStrokesAreNotSplitIntoTextRows() {
  val strokes=listOf(arrayOf(floatArrayOf(0f,0f),floatArrayOf(100f,0f)),
   arrayOf(floatArrayOf(10f,30f),floatArrayOf(90f,30f)),arrayOf(floatArrayOf(0f,60f),floatArrayOf(100f,60f)))
  assertEquals(1,InkLayout.analyze(strokes).lines.size)
 }
}
