// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The capture thread never waits on JNI. Only the single decoder worker waits here. */
internal class PendingVoiceDecoder : OfflineVoiceDecoder {
    private val ready = CountDownLatch(1)
    @Volatile private var delegate: OfflineVoiceDecoder? = null

    @Synchronized fun attach(decoder: OfflineVoiceDecoder): Boolean {
        if (ready.count == 0L) return false
        delegate = decoder
        ready.countDown()
        return true
    }

    @Synchronized fun cancelWait() = ready.countDown()

    private fun decoder(): OfflineVoiceDecoder {
        if (!ready.await(95, TimeUnit.SECONDS)) throw IOException("语音模型准备超时")
        return delegate ?: throw IOException("录音已取消")
    }

    val current get() = delegate
    fun awaitReady() { decoder() }
    override fun acceptWaveForm(samples: ShortArray, count: Int) = decoder().acceptWaveForm(samples, count)
    override val partialResult get() = decoder().partialResult
    override val result get() = decoder().result
    override val finalResult get() = decoder().finalResult
    override fun close() {
        cancelWait()
        delegate?.close()
    }
}

internal object VoiceStartup {
    fun retention(totalMiB: Long, freeMiB: Long, constrained: Boolean, recent: Boolean): Long {
        if (constrained || freeMiB < 2048 || totalMiB < 5500) return 0
        val seconds = when {
            totalMiB >= 14000 && freeMiB >= 4096 -> if (recent) 240 else 180
            totalMiB >= 10500 && freeMiB >= 3072 -> if (recent) 150 else 120
            totalMiB >= 7200 && freeMiB >= 2560 -> if (recent) 90 else 60
            else -> 20
        }
        return seconds * 1000L
    }

    fun threads(cores: Int, constrained: Boolean) = when {
        constrained || cores <= 4 -> 2
        cores >= 8 -> 4
        else -> 3
    }
}
