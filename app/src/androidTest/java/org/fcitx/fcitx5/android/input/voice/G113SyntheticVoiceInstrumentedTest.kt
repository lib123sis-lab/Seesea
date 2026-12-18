package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in synthetic speech evidence only; never opens AudioRecord or a speaker. */
class G113SyntheticVoiceInstrumentedTest {
    @Test fun decodeSyntheticUnitFixture() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("v058_g113_synthetic") == "1")
        val model = SherpaVoiceModels.BILINGUAL
        val bytes = instrumentation.context.assets.open("g113-unit.wav").use { it.readBytes() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        check(digest == "baaa23821fddb796c92a2700c4e6dd08b54fffcc38c9b69a2b4f1b92680385e5") {
            "Fixture digest mismatch; no audio may be decoded or logged"
        }
        // Both distances in the original recording are 3.5 km. The second
        // synthetic recording explicitly says "距离是三十五公里".
        val integer = instrumentation.context.assets.open("g113-integer.wav").use { it.readBytes() }
        check(MessageDigest.getInstance("SHA-256").digest(integer)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) } ==
            "e3c38fb9d1eb9a8aa9c1c4343806e8da67ff78f9b1abbbe328e62733cb2ad60a")
        val samples = pcm16Mono16k(bytes) + ShortArray(16_000) + pcm16Mono16k(integer)
        val target = instrumentation.targetContext
        val root = File.createTempFile("g113-synthetic-", ".tmp", target.cacheDir)
        check(root.delete() && root.mkdir())
        val names = mutableSetOf<String>()
        val isolated = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
            override fun getCacheDir(): File = root
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val isolatedName = "${root.name}-$name"
                synchronized(names) { names.add(isolatedName) }
                return target.getSharedPreferences(isolatedName, mode)
            }
        }
        try {
            check(SherpaVoiceModels.ensureBundled(isolated) && SherpaVoiceModels.isAvailable(isolated, model))
            val recognizer = SherpaVoiceModels.createRecognizer(isolated, model)
            try {
                var observedResults = 0
                val decoder = SherpaStreamingVoiceDecoder(recognizer, recognizer.createStream()) { counts ->
                    observedResults++
                    Log.i("G113Synthetic", "model=$model phase=${counts.phase} " +
                        "tokens=${counts.tokens} scores=${counts.scores} negative=${counts.negative} " +
                        "zero=${counts.zero} positive=${counts.positive} nonfinite=${counts.nonfinite}")
                }
                try {
                    var formatted = ""
                    var segments = 0
                    val rawSegments = StringBuilder()
                    fun acceptResult(result: String, phase: String) {
                        val json = JSONObject(result)
                        val raw = json.optString("text")
                        if (raw.isBlank()) return
                        val confidence = json.optDouble("conf", Double.NaN).toFloat()
                        assertTrue("nonempty aligned sherpa scores produce a valid probability",
                            VoiceAcousticConfidence.usable(confidence))
                        rawSegments.append(raw)
                        val boosted = AccentLexicon.boost(raw)
                        formatted = VoiceTextFormatter.appendFinal("cn", formatted, boosted)
                        segments++
                        Log.i("G113Synthetic", "model=$model phase=$phase conf_present=${json.has("conf")} conf=${json.optDouble("conf", Double.NaN)} segment=$segments")
                    }
                    var offset = 0
                    while (offset < samples.size) {
                        val end = minOf(offset + 3200, samples.size)
                        val packet = samples.copyOfRange(offset, end)
                        if (decoder.acceptWaveForm(packet, packet.size)) acceptResult(decoder.result, "endpoint")
                        offset = end
                    }
                    acceptResult(decoder.finalResult, "final")
                    assertTrue("synthetic speech produced no final text", segments > 0 && formatted.isNotBlank())
                    assertEquals("missing structural callback", segments, observedResults)
                    assertTrue("the recognized phrase must survive formatting", "今天" in rawSegments && "今天" in formatted)
                    assertTrue("synthetic fixture recognition missed a spoken number; raw acoustic quality is not proven",
                        rawSegments.contains("三点五公里") && rawSegments.contains("零下十二度") &&
                            rawSegments.indexOf("三十五公里") > rawSegments.indexOf("零下十二度"))
                } finally { decoder.close() }
            } finally { recognizer.release() }
        } finally {
            names.forEach(target::deleteSharedPreferences)
            root.deleteRecursively()
        }
    }

    private fun pcm16Mono16k(bytes: ByteArray): ShortArray {
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun fourcc(offset: Int) = String(bytes, offset, 4, Charsets.US_ASCII)
        require(bytes.size >= 44 && fourcc(0) == "RIFF" && fourcc(8) == "WAVE")
        var offset = 12
        var formatOk = false
        var dataOffset = -1
        var dataLength = 0
        while (offset + 8 <= bytes.size) {
            val tag = fourcc(offset)
            val length = input.getInt(offset + 4)
            require(length >= 0 && length <= bytes.size - offset - 8)
            val start = offset + 8
            if (tag == "fmt ") {
                require(length >= 16)
                formatOk = input.getShort(start).toInt() == 1 && input.getShort(start + 2).toInt() == 1 &&
                    input.getInt(start + 4) == 16_000 && input.getShort(start + 14).toInt() == 16
            } else if (tag == "data") {
                dataOffset = start
                dataLength = length
            }
            offset = start + length + (length and 1)
        }
        require(formatOk && dataOffset >= 0 && dataLength > 0 && dataLength % 2 == 0)
        return ShortArray(dataLength / 2) { index -> input.getShort(dataOffset + index * 2) }
    }
}
