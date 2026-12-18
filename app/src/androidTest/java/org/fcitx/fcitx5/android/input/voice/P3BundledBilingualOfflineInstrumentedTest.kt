package org.fcitx.fcitx5.android.input.voice

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * P3 验收：随包的中英双语模型在**断网**条件下能否直接从 APK 真实解码。
 * 只走 bundled 路径（绝不调用 SherpaModelDownloader），喂入 androidTest 自带的
 * 16k 单声道合成语音，断言能拿到非空文本。
 *
 * 运行：
 *   gradlew :app:connectedDebugAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=org.fcitx.fcitx5.android.input.voice.P3BundledBilingualOfflineInstrumentedTest \
 *     -Pandroid.testInstrumentationRunnerArguments.v058_p3_offline=1
 */
class P3BundledBilingualOfflineInstrumentedTest {

    @Test
    fun bundledBilingualModelDecodesWithNetworkOff() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue("opt-in: -Pandroid.testInstrumentationRunnerArguments.v058_p3_offline=1",
            InstrumentationRegistry.getArguments().getString("v058_p3_offline") == "1")
        val context = instrumentation.targetContext

        // 1) 随包模型必须已经「可用」，且不依赖任何下载。
        assertTrue("bilingual model should be bundled and available",
            SherpaVoiceModels.isAvailable(context, SherpaVoiceModels.BILINGUAL))

        // 2) The APK must supply all four model assets, even after an upgrade.
        assertTrue("missing speech assets", SherpaVoiceModels.ensureBundled(context))
        val dir = SherpaVoiceModels.directory(context, SherpaVoiceModels.BILINGUAL)
        val freshInstall = !dir.exists()

        // 3) 真实解码音频：默认用 androidTest 自带的合成语音；
        //    可选 -e v058_p3_wav <文件名> 指定 filesDir 下的 wav（用于真机人声/中英混说样本）。
        val wavName = InstrumentationRegistry.getArguments().getString("v058_p3_wav").orEmpty()
        val bytes = if (wavName.isNotBlank()) {
            val external = File(context.filesDir, wavName)
            assertTrue("wav not found: ${external.absolutePath}", external.isFile)
            external.readBytes()
        } else {
            instrumentation.context.assets.open("g113-unit.wav").use { it.readBytes() }
        }
        val samples = pcm16Mono16k(bytes)
        val recognizer = SherpaVoiceModels.createRecognizer(context, SherpaVoiceModels.BILINGUAL)
        try {
            assertTrue("unexpected disk fallback", recognizer.config.modelConfig.tokens ==
                "${SherpaVoiceModels.BUNDLED_ROOT}/tokens.txt")
            if (freshInstall) assertTrue("unexpected private copy", !dir.exists())
            val decoder = SherpaStreamingVoiceDecoder(recognizer, recognizer.createStream()) {}
            try {
                val raw = StringBuilder()
                val partials = mutableListOf<String>()
                var offset = 0
                while (offset < samples.size) {
                    val end = minOf(offset + 3200, samples.size)
                    val packet = samples.copyOfRange(offset, end)
                    if (decoder.acceptWaveForm(packet, packet.size)) raw.append(textOf(decoder.result))
                    else {
                        val partial = JSONObject(decoder.partialResult).optString("partial")
                        if (partial.isNotBlank() && partial != partials.lastOrNull()) partials.add(partial)
                    }
                    offset = end
                }
                if (wavName.isBlank()) {
                    Log.i(TAG, "distinct live partials=${partials.size}")
                    assertTrue("No incremental speech before finalization", partials.size >= 2)
                    instrumentation.runOnMainSync {
                        val row = android.widget.LinearLayout(context)
                        val scroll = android.widget.HorizontalScrollView(context).apply { addView(row) }
                        val draft = android.widget.TextView(context)
                        for (partial in partials) {
                            draft.text = partial
                            assertTrue(VoiceTranscriptRow.show(row, scroll, draft, 48))
                            assertTrue(row.childCount == 1 && row.getChildAt(0) === draft)
                        }
                        draft.text = ""
                        assertTrue(!VoiceTranscriptRow.show(row, scroll, draft, 48) && row.childCount == 0)
                    }
                }
                raw.append(textOf(decoder.finalResult))
                assertTrue("flush repeated without new audio", textOf(decoder.finalResult).isEmpty())
                Log.i(TAG, "offline transcript(${wavName.ifBlank { "g113-unit.wav" }})=$raw")
                assertTrue("offline decode produced no text", raw.isNotBlank())
            } finally {
                decoder.close()
            }
        } finally {
            recognizer.release()
        }
    }

    private fun textOf(result: String): String =
        runCatching { JSONObject(result).optString("text") }.getOrDefault("")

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

    private companion object {
        const val TAG = "P3OfflineBilingual"
    }
}
