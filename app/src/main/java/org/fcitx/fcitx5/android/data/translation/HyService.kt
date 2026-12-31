// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import android.app.Service
import org.fcitx.fcitx5.android.core.runtime.ModelResidency
import android.content.Intent
import android.os.*
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Non-exported, single-client inference. No network, input connection or editor state here. */
internal class HyService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val epoch = AtomicInteger()
    private val main = Handler(Looper.getMainLooper())
    private val release = Runnable {
        val expected = epoch.get()
        if (!worker.isShutdown) worker.execute {
            if (loaded && epoch.get() == expected) {
                HyNative.release()
                loaded = false
            }
        }
    }
    @Volatile private var loaded = false

    private var owner: Messenger? = null
    private var ownerId = 0

    private val messenger = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (worker.isShutdown) return@Handler true
        if (msg.what == PREPARE) {
            if (!loaded && owner == null) {
                val expected = epoch.get()
                worker.execute {
                    if (epoch.get() == expected) runCatching { verifyModel(expected) }
                }
            }
            return@Handler true
        }
        if (msg.what == EVICT_IDLE) {
            // Stop a speculative verifier at its next chunk, preserving active requests.
            if (owner == null) epoch.incrementAndGet()
            // This runs after any active inference, never cancels a request and is
            // invalidated if another request arrives before the worker can release.
            main.removeCallbacks(release)
            release.run()
            return@Handler true
        }
        if (msg.replyTo == null) return@Handler true
        if (msg.what == CANCEL) {
            // A stale panel may close after a settings request has started.
            if (owner != msg.replyTo || ownerId != msg.arg1) return@Handler true
            owner = null
        } else if (msg.what == RUN) {
            val superseded = owner
            if (superseded != null) runCatching {
                superseded.send(Message.obtain(null, ERROR, ownerId, 0))
            }
            owner = msg.replyTo
            ownerId = msg.arg1
        } else return@Handler true
        val id = epoch.incrementAndGet()
        if (loaded) HyNative.cancel()
        main.removeCallbacks(release)
        if (msg.what == RUN) {
            val reply = msg.replyTo
            val prompt = msg.data.getString(TEXT).orEmpty()
            val request = msg.arg1
            val stream = msg.arg2 != FINAL_ONLY
            worker.execute {
                if (epoch.get() != id) return@execute
                val result = Message.obtain(null, ERROR, request, 0)
                try {
                    verifyModel(id)
                    if (epoch.get() != id) return@execute
                    loaded = true
                    val output = assets.openFd(ASSET).use { asset ->
                        if (asset.length != SIZE) throw java.io.IOException("Unexpected model length")
                        val threads = HyWorkers.count(Runtime.getRuntime().availableProcessors(), conserving())
                        HyNative.translate(asset.parcelFileDescriptor.fd, asset.startOffset, prompt,
                            { epoch.get() == id }, threads) { prefix ->
                            if (stream && epoch.get() == id) {
                                val partial = Message.obtain(null, PARTIAL, request, 0)
                                partial.data = Bundle().apply { putString(TEXT, prefix) }
                                runCatching { reply.send(partial) }
                            }
                        }
                    }.trim()
                    if (output.isNotBlank()) {
                        result.what = OK
                        result.data = Bundle().apply { putString(TEXT, output) }
                    }
                } catch (_: IllegalArgumentException) {
                    result.what = TOO_LONG
                } catch (_: java.io.IOException) {
                    result.what = STORAGE
                } catch (_: Exception) {
                    // Do not log user content.
                } catch (_: LinkageError) {
                    loaded = false
                }
                if (epoch.get() == id) {
                    main.post {
                        if (epoch.get() == id) {
                            owner = null
                            // Do not inspect Message fields after handing the reply to Binder.
                            val succeeded = result.what == OK
                            runCatching { reply.send(result) }
                            main.removeCallbacks(release)
                            main.postDelayed(release, ModelResidency.keepWarmMs(
                                ModelResidency.Kind.TRANSLATION, !succeeded || conserving()))
                        }
                    }
                }
            }
        } else main.postDelayed(release, 2_000L)
        true
    })

    private fun conserving(): Boolean = runCatching {
        val power = getSystemService(PowerManager::class.java)
        val manager = getSystemService(android.app.ActivityManager::class.java)
        val memory = android.app.ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        manager.isLowRamDevice || memory.lowMemory ||
            !ModelResidency.mayPrewarm(SystemClock.elapsedRealtime()) ||
            ModelResidency.tightBudget(memory.availMem, memory.threshold) ||
            power.isPowerSaveMode || (Build.VERSION.SDK_INT >= 29 &&
                power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE)
    }.getOrDefault(true)

    private fun verifyModel(id: Int) {
        verifier.verify({ id == epoch.get() }) {
            // Uncompressed asset. AssetInputStream.skip seeks directly to the previous offset.
            assets.open(ASSET, android.content.res.AssetManager.ACCESS_RANDOM)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        ModelResidency.pressure(android.os.SystemClock.elapsedRealtime())
        main.removeCallbacks(release)
        release.run()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (ModelResidency.underPressure(level)) ModelResidency.pressure(android.os.SystemClock.elapsedRealtime())
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            // Serialize behind active inference. A newer request invalidates this trim.
            main.removeCallbacks(release)
            release.run()
        }
    }

    override fun onBind(intent: Intent): IBinder = messenger.binder
    override fun onDestroy() {
        epoch.incrementAndGet()
        owner = null
        main.removeCallbacks(release)
        if (loaded) HyNative.cancel()
        worker.execute { if (loaded) HyNative.release() }
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        const val RUN = 1
        const val CANCEL = 2
        const val OK = 3
        const val TOO_LONG = 4
        const val ERROR = 5
        const val STORAGE = 6
        const val EVICT_IDLE = 8
        const val PREPARE = 9
        const val PARTIAL = 7
        const val FINAL_ONLY = 1 // RUN arg2
        const val TEXT = "text"
        private const val ASSET = "translation/Hy-MT2-1.8B-1.25Bit.gguf"
        const val SIZE = 398068896L
        const val HASH = "27b50a028f454891d3a38368bd8e3517f2c5d17c8196c881361f40dc095b7601"
        // Android restarts this process on APK replacement. Rebinding to the same
        // installed package must not hash the entire 380 MiB entry again.
        private val verifier by lazy { BundledModelVerifier(SIZE, HASH) }
    }
}
