// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.utils.audioManager
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class KeySound(
    val id: String,
    @androidx.annotation.StringRes val name: Int,
    @androidx.annotation.DrawableRes val icon: Int,
    @androidx.annotation.RawRes val resource: Int = 0
) {
    fun displayName(context: Context): String = context.getString(name)

    companion object {
        const val PREFERENCE = "key_sound"
        val SYSTEM = KeySound("system", R.string.tone_system, R.drawable.sound_system)
        val ADELIE = KeySound("adelie", R.string.tone_adelie, R.drawable.sound_adelie, R.raw.key_sound_adelie)
        val entries = listOf(SYSTEM, ADELIE) + proceduralKeySounds()
        private val byId = entries.associateBy { it.id }
        val validIds get() = byId.keys

        fun resolve(saved: String, penguin: Boolean): KeySound =
            byId[saved] ?: if (penguin) ADELIE else SYSTEM
    }
}

internal object KeySounds {
    private val prefs get() = AppPrefs.getInstance().keyboard

    // The IME and the settings activity share the same direct-boot-aware preference store.
    fun current(): KeySound =
        KeySound.resolve(prefs.keySound.getValue(), ThemeManager.isPenguin())

    fun selectAndPreview(context: Context, tone: KeySound) {
        prefs.keySound.setValue(tone.id)
        enqueue(context, Playback(AudioManager.FX_KEYPRESS_STANDARD, preview = true), tone)
    }

    fun prepare(context: Context) = enqueue(context, null)

    fun press(context: Context, fx: Int) = enqueue(context, Playback(fx))

    // Keep resource loading, audio service calls and pool lifetime off the input thread.
    private val worker = ScheduledThreadPoolExecutor(1) { task -> Thread(task, "KeySounds") }.apply {
        removeOnCancelPolicy = true
        setKeepAliveTime(5, TimeUnit.SECONDS)
        allowCoreThreadTimeOut(true)
    }
    private var cleanup: ScheduledFuture<*>? = null
    private var pool: SoundPool? = null
    private const val MAX_SAMPLES = 6
    private val samples = LinkedHashMap<KeySound, Sample>(MAX_SAMPLES, .75f, true)
    private class Sample(var id: Int, var loading: Boolean = id != 0)
    private class Playback(val fx: Int, val preview: Boolean = false)
    private var pending: Pair<Sample, Playback>? = null
    private var stream = 0

    private fun enqueue(context: Context, playback: Playback?, preview: KeySound? = null) {
        val app = context.applicationContext
        worker.execute {
            val tone = preview ?: current()
            if (tone == KeySound.SYSTEM) {
                pending = null
                if (stream != 0) pool?.stop(stream)
                stream = 0
                if (playback != null) play(app, playback, 0)
                return@execute
            }
            cleanup?.cancel(false)
            cleanup = worker.schedule({ release() }, 30, TimeUnit.SECONDS)
            val sample = samples.getOrPut(tone) {
                if (samples.size >= MAX_SAMPLES) {
                    val oldest = samples.entries.iterator()
                    val evicted = oldest.next().value
                    oldest.remove()
                    if (evicted.id != 0) pool?.unload(evicted.id)
                }
                Sample(runCatching {
                    val bank = pool ?: createPool(app).also { pool = it }
                    bank.load(app, tone.resource, 1)
                }.getOrDefault(0))
            }
            // A cold load may span multiple taps. Only the most recent tap may play on completion.
            if (pending?.first !== sample) pending = null
            if (playback == null) return@execute
            if (sample.loading) pending = sample to playback
            else play(app, playback, sample.id)
        }
    }

    private fun createPool(app: Context): SoundPool = SoundPool.Builder()
        .setMaxStreams(1)
        .setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build())
        .build().apply {
            setOnLoadCompleteListener { bank, id, status ->
                worker.execute {
                    if (pool !== bank) return@execute
                    val sample = samples.values.firstOrNull { it.id == id } ?: return@execute
                    sample.loading = false
                    if (status != 0) sample.id = 0
                    val next = pending ?: return@execute
                    if (next.first !== sample) return@execute
                    pending = null
                    play(app, next.second, sample.id)
                }
            }
        }

    private fun play(app: Context, playback: Playback, sample: Int) {
        if (!playback.preview && !InputFeedbacks.soundAllowed()) return
        val audio = app.audioManager
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL || audio.isStreamMute(AudioManager.STREAM_SYSTEM)) return
        val volume = prefs.soundOnKeyPressVolume.getValue().coerceIn(0, 100)
        if (sample != 0) {
            val gain = if (volume == 0) 1f else volume / 100f
            stream = pool?.play(sample, gain, gain, 1, 0, 1f) ?: 0
            if (stream != 0) return
        }
        audio.playSoundEffect(playback.fx, if (volume == 0) -1f else volume / 100f)
    }

    private fun release() {
        pending = null
        stream = 0
        samples.clear()
        pool?.release()
        pool = null
        cleanup = null
    }
}
