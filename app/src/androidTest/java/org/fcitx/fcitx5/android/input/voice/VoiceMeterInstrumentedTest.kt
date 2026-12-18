package org.fcitx.fcitx5.android.input.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import org.fcitx.fcitx5.android.ui.main.MainActivity
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** No saved audio, no preference changes. The acoustic case runs only with an explicit argument. */
class VoiceMeterInstrumentedTest {
    @Test fun syntheticPcmChangesTheRealWaveformDrawing() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = VoiceWaveformView(instrumentation.targetContext).apply { barColor = Color.BLACK }
            view.measure(View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(48, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, 240, 48)
            fun pixels(): Int {
                val bitmap = Bitmap.createBitmap(240, 48, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                var count = 0
                for (y in 0 until bitmap.height) for (x in 0 until bitmap.width)
                    if (Color.alpha(bitmap.getPixel(x, y)) != 0) count++
                bitmap.recycle()
                return count
            }
            view.clear()
            val silent = pixels()
            val meter = VoiceLevelMeter()
            val sample = ShortArray(3200) { if (it % 2 == 0) 6000 else -6000 }
            repeat(48) { frame ->
                val level = meter.sample(sample, sample.size, frame * 200L)
                assertNotNull(level)
                view.pushLevel(level!!)
            }
            assertTrue("nonzero PCM must paint a wave", pixels() > silent)
            val trace = Bitmap.createBitmap(240, 48, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(trace))
            assertTrue("wave must be continuous", (1..238).all { x ->
                (0 until 48).any { y -> Color.alpha(trace.getPixel(x, y)) > 0 }
            })
            trace.recycle()
            view.clear()
            assertEquals(silent, pixels())
        }
    }

    @Test fun optInAcousticLoopbackReportsOnlyAggregateLevels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue("requires explicit voice_acoustic_loopback=1", InstrumentationRegistry.getArguments().getString("voice_acoustic_loopback") == "1")
        val context = instrumentation.targetContext
        assumeTrue("microphone permission must already be granted", context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        var recorder: OfflineRecorder? = null
        var track: AudioTrack? = null
        try {
            instrumentation.waitForIdleSync()
            val deadline = SystemClock.uptimeMillis() + 5000L
            var focused = false
            while (!focused && SystemClock.uptimeMillis() < deadline) {
                instrumentation.runOnMainSync { focused = activity.hasWindowFocus() }
                if (!focused) SystemClock.sleep(50)
            }
            assumeTrue("target activity must be visible", focused)
            val callbacks = AtomicInteger()
            val decoderPackets = AtomicInteger()
            val decoderPeak = AtomicInteger()
            val meterPeak = AtomicInteger()
            val ambientMeterPeak = AtomicInteger()
            val playbackMeterPeak = AtomicInteger()
            val ambientDecoderPeak = AtomicInteger()
            val playbackDecoderPeak = AtomicInteger()
            val playbackStarted = AtomicBoolean(false)
            val partials = AtomicInteger()
            val decoder = object : OfflineVoiceDecoder {
                override fun acceptWaveForm(samples: ShortArray, count: Int): Boolean {
                    var peak = 0
                    for (i in 0 until count) peak = max(peak, abs(samples[i].toInt()))
                    decoderPeak.updateAndGet { max(it, peak) }
                    val stagePeak = if (playbackStarted.get()) playbackDecoderPeak else ambientDecoderPeak
                    stagePeak.updateAndGet { max(it, peak) }
                    decoderPackets.incrementAndGet()
                    return false
                }
                override val result = "{\"text\":\"\"}"
                override val partialResult = "{\"partial\":\"\"}"
                override val finalResult = "{\"text\":\"\"}"
                override fun close() = Unit
            }
            val ambientReady = CountDownLatch(4)
            val playbackReady = CountDownLatch(4)
            recorder = OfflineRecorder(decoder, onLevel = { level ->
                val permille = (level * 1000f).toInt()
                meterPeak.updateAndGet { max(it, permille) }
                if (playbackStarted.get()) {
                    playbackMeterPeak.updateAndGet { max(it, permille) }
                    playbackReady.countDown()
                } else {
                    ambientMeterPeak.updateAndGet { max(it, permille) }
                    ambientReady.countDown()
                }
                callbacks.incrementAndGet()
            })
            val listener = object : VoiceRecognitionListener {
                override fun onPartialResult(hypothesis: String?) { partials.incrementAndGet() }
                override fun onResult(hypothesis: String?) = Unit
                override fun onFinalResult(hypothesis: String?) = Unit
                override fun onError(exception: Exception?) = Unit
                override fun onTimeout() = Unit
            }
            assertTrue(recorder.startListening(listener))
            assertTrue("no ambient level callbacks", ambientReady.await(4, TimeUnit.SECONDS))
            val rate = 16000
            val tone = ShortArray(rate * 2) { i -> (sin(2.0 * PI * 440.0 * i / rate) * 22000).toInt().toShort() }
            @Suppress("DEPRECATION")
            track = AudioTrack(AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT, tone.size * 2, AudioTrack.MODE_STATIC)
            assertEquals(tone.size, track.write(tone, 0, tone.size))
            assertEquals(AudioTrack.STATE_INITIALIZED, track.state)
            assertEquals(AudioTrack.SUCCESS, track.setLoopPoints(0, tone.size, -1))
            track.play()
            playbackStarted.set(true)
            assertTrue("no playback level callbacks", playbackReady.await(4, TimeUnit.SECONDS))
            SystemClock.sleep(1800)
            instrumentation.waitForIdleSync()
            val result = Bundle().apply {
                putInt("meter_peak_permille", meterPeak.get())
                putInt("meter_callbacks", callbacks.get())
                putInt("decoder_peak_pcm", decoderPeak.get())
                putInt("decoder_packets", decoderPackets.get())
                putInt("partial_callbacks", partials.get())
                putInt("ambient_meter_peak_permille", ambientMeterPeak.get())
                putInt("playback_meter_peak_permille", playbackMeterPeak.get())
                putInt("ambient_decoder_peak_pcm", ambientDecoderPeak.get())
                putInt("playback_decoder_peak_pcm", playbackDecoderPeak.get())
            }
            // Code 2 is an in-progress metric, not the JUnit failure code (-1).
            instrumentation.sendStatus(2, result)
            assertTrue("decoder received no PCM packets", decoderPackets.get() > 0)
        } finally {
            runCatching { track?.stop() }
            runCatching { track?.release() }
            val released = CountDownLatch(1)
            recorder?.shutdown { released.countDown() }
            val releasedOk = recorder == null || released.await(5, TimeUnit.SECONDS)
            instrumentation.runOnMainSync { activity.finish() }
            assertTrue("recorder did not release", releasedOk)
        }
    }
}
