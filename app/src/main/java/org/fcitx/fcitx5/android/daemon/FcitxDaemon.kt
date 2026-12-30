/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.daemon

import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.Fcitx
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FcitxLifecycle
import org.fcitx.fcitx5.android.core.FcitxLifecycleObserver
import org.fcitx.fcitx5.android.core.lifeCycleScope
import org.fcitx.fcitx5.android.core.whenReady
import org.fcitx.fcitx5.android.data.backup.NativeRestorePause
import org.fcitx.fcitx5.android.input.candidates.StartupTrace
import org.fcitx.fcitx5.android.daemon.FcitxDaemon.connect
import org.fcitx.fcitx5.android.daemon.FcitxDaemon.disconnect
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.notificationManager
import timber.log.Timber
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Manage the singleton instance of [Fcitx]
 *
 * To use fcitx, client should call [connect] to obtain a [FcitxConnection],
 * and call [disconnect] on client destroyed. Client should not leak the instance of [FcitxAPI],
 * and must use [FcitxConnection] to access fcitx functionalities.
 *
 * The instance of [Fcitx] always exists,but whether the dispatcher runs and callback works depend on clients, i.e.
 * if no clients are connected, [Fcitx.stop] will be called.
 *
 * Functions are thread-safe in this class.
 */
object FcitxDaemon {

    private val realFcitx by lazy {
        val constructionStarted = SystemClock.elapsedRealtime()
        Fcitx(appContext).apply {
            Timber.i("Startup engine constructed elapsedMs=%d",
                SystemClock.elapsedRealtime() - constructionStarted)
            // Measure readiness itself, rather than treating asynchronous start() return as ready.
            var startupStarted = 0L
            lifecycle.addObserver(FcitxLifecycleObserver { event ->
                when (event) {
                    FcitxLifecycle.Event.ON_START -> startupStarted = SystemClock.elapsedRealtime()
                    FcitxLifecycle.Event.ON_READY -> {
                        Timber.i("Startup engine ready elapsedMs=%d", SystemClock.elapsedRealtime() - startupStarted)
                        org.fcitx.fcitx5.android.input.candidates.CandidateWarmup.onFirstEngineReady()
                    }
                    else -> Unit
                }
            })
        }
    }

    // don't leak fcitx instance
    private val fcitxImpl by lazy {
        object : FcitxAPI by realFcitx {
            override suspend fun sentenceAlternatives(query: String) = realFcitx.sentenceAlternatives(query)

            // These API defaults reject requests when there is no live engine. Forward explicitly
            // so incremental builds cannot leave this facade using those default implementations.
            override suspend fun getCandidatesForEvent(event: FcitxEvent.CandidateListEvent.Data, offset: Int, limit: Int) =
                realFcitx.getCandidatesForEvent(event, offset, limit)

            override suspend fun selectCandidateForEvent(event: FcitxEvent.CandidateListEvent.Data, index: Int, text: String, client: String, panel: String) =
                realFcitx.selectCandidateForEvent(event, index, text, client, panel)

            override suspend fun offsetCandidatePageForEvent(event: FcitxEvent.CandidateListEvent.Data) =
                realFcitx.offsetCandidatePageForEvent(event)

            override fun isCandidateEventCurrent(event: FcitxEvent.CandidateListEvent.Data, client: String, panel: String) =
                realFcitx.isCandidateEventCurrent(event, client, panel)
        }
    }

    private val restorePause by lazy {
        NativeRestorePause(object : NativeRestorePause.Engine {
            override fun state(): NativeRestorePause.State =
                NativeRestorePause.State.valueOf(realFcitx.lifecycle.currentState.name)
            override fun save() { runBlocking { realFcitx.save() } }
            override fun stop() { realFcitx.stop() }
        })
    }
    private val restoreAvailable = MutableStateFlow(true)

    private fun mkConnection(name: String) = object : FcitxConnection {

        private inline fun <T> ensureConnected(block: () -> T) =
            if (lock.withLock { name in clients })
                block()
            else throw IllegalStateException("$name is disconnected")

        override fun <T> runImmediately(block: suspend FcitxAPI.() -> T): T = ensureConnected {
            runBlocking(realFcitx.lifeCycleScope.coroutineContext) {
                block(fcitxImpl)
            }
        }

        override fun <T> runImmediatelyIfReady(block: suspend FcitxAPI.() -> T): T? = ensureConnected {
            val permit = lock.withLock {
                if (name in clients && realFcitx.isReady) restorePause.tryEnterCall() else null
            } ?: return@ensureConnected null
            try { runBlocking(realFcitx.lifeCycleScope.coroutineContext) { block(fcitxImpl) } }
            finally { permit.close() }
        }

        override suspend fun <T> runOnReady(block: suspend FcitxAPI.() -> T): T =
            withReadyEngine(
                tryEnter = {
                    lock.withLock {
                        check(name in clients) { "$name is disconnected" }
                        if (restoreAvailable.value && realFcitx.isReady) restorePause.tryEnterCall() else null
                    }
                },
                awaitReady = {
                    restoreAvailable.first { it }
                    withContext(Dispatchers.IO) {
                        lock.withLock {
                            check(name in clients) { "$name is disconnected" }
                            if (restorePause.allowsStartup() && realFcitx.lifecycle.currentState == FcitxLifecycle.State.STOPPED) {
                                realFcitx.start()
                            }
                        }
                    }
                    realFcitx.lifecycle.whenReady { Unit }
                }
            ) { block(fcitxImpl) }

        override fun runIfReady(block: suspend FcitxAPI.() -> Unit) {
            ensureConnected {
                if (restorePause.allowsStartup() && realFcitx.isReady)
                    realFcitx.lifeCycleScope.launch {
                        val permit = lock.withLock {
                            if (name in clients && realFcitx.isReady) restorePause.tryEnterCall() else null
                        } ?: return@launch
                        try { block(fcitxImpl) } finally { permit.close() }
                    }
            }
        }

        override val lifecycleScope: CoroutineScope
            get() = realFcitx.lifecycle.lifecycleScope

    }

    /**
     * 首次打字 5 秒延迟整改：把「构造引擎 + 启动引擎（JNI / 插件 / 词表）」从 IME 服务的
     * main 线程上挪走，提前到进程启动的后台线程。
     *
     * 为什么快：
     * - [connect] 会同步构造 `realFcitx`（加载 JNI、建插件管理器）并在调用线程上 `start()`；
     *   IME 服务在 `onCreate` 里调它，等于让首帧等引擎。
     * - 这里提前把这两步做掉，服务随后 `connect()` 时引擎已经在 STARTED/READY，`start()` 被跳过。
     *
     * 安全阀：如果 [PREWARM_IDLE_RELEASE_MS] 内没有任何 client 连上（例如用户只是打开了 App、
     * 并没有调起输入法），就把引擎放掉，保持「无 client 不常驻」的省电语义。
     *
     * 幂等：一个进程只跑一次；调用方无需关心耗时。
     */
    fun prewarmAsync(reason: String = "startup") {
        if (!prewarmStarted.compareAndSet(false, true)) return
        Thread({
            val began = SystemClock.elapsedRealtime()
            try {
                StartupTrace.mark("engine.prewarm")
                // 首次访问 lazy 会构造 Fcitx：JNI + 插件管理器，是最贵的一段。
                val fcitx = realFcitx
                val started = lock.withLock {
                    if (clients.isNotEmpty()) return@withLock false
                    if (restorePause.allowsStartup() &&
                        fcitx.lifecycle.currentState == FcitxLifecycle.State.STOPPED
                    ) {
                        Timber.i("Startup engine prewarm starting (reason=%s)", reason)
                        fcitx.start()
                        true
                    } else {
                        false
                    }
                }
                StartupTrace.mark("engine.prewarm.dispatch")
                if (started) awaitStartupClient()
            } catch (t: Throwable) {
                Timber.w(t, "engine prewarm failed (reason=%s)", reason)
            } finally {
                Timber.i(
                    "Startup engine prewarm done in %dms (reason=%s)",
                    SystemClock.elapsedRealtime() - began, reason
                )
            }
        }, "fcitx-engine-prewarm").apply { isDaemon = true }.start()
    }

    /** 等第一个 client 连上；超时且仍然没有 client 时把引擎放掉（与 [disconnect] 的省电策略一致）。 */
    private fun awaitStartupClient() {
        val deadline = SystemClock.elapsedRealtime() + PREWARM_IDLE_RELEASE_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(200L)
            if (lock.withLock { clients.isNotEmpty() }) return
        }
        lock.withLock {
            if (clients.isEmpty() && restorePause.allowsStartup() && realFcitx.isReady) {
                Timber.i("Startup engine prewarm idle: releasing native engine")
                realFcitx.stop()
            }
        }
    }

    private val prewarmStarted = AtomicBoolean(false)

    private const val PREWARM_IDLE_RELEASE_MS = 20_000L

    private val lock = ReentrantLock()

    private val clients = mutableMapOf<String, FcitxConnection>()
    private val clientsChangedListeners = CopyOnWriteArraySet<() -> Unit>()

    fun addClientsChangedListener(listener: () -> Unit) { clientsChangedListeners.add(listener) }
    fun removeClientsChangedListener(listener: () -> Unit) { clientsChangedListeners.remove(listener) }
    private fun notifyClientsChanged() {
        // Never call client code while holding the engine lock.
        clientsChangedListeners.forEach { listener ->
            runCatching { listener() }.onFailure { Timber.w(it, "Client state observer failed") }
        }
    }

    /**
     * Create a connection
     */
    fun connect(name: String): FcitxConnection {
        var changed = false
        val connection = lock.withLock {
            clients[name] ?: run {
                if (restorePause.allowsStartup() && realFcitx.lifecycle.currentState == FcitxLifecycle.State.STOPPED) {
                    Timber.d("FcitxDaemon start fcitx")
                    realFcitx.start()
                }
                mkConnection(name).also { clients[name] = it; changed = true }
            }
        }
        if (changed) notifyClientsChanged()
        return connection
    }

    /** Dispose the connection and let idle clients re-evaluate after the lock is released. */
    fun disconnect(name: String) {
        val changed = lock.withLock {
            if (clients.remove(name) == null) return@withLock false
            if (clients.isEmpty() && restorePause.allowsStartup()) {
                Timber.d("FcitxDaemon stop fcitx")
                realFcitx.stop()
            }
            true
        }
        if (changed) notifyClientsChanged()
    }

    /** Keep the ready check and the native save together with respect to stop/restart.
     * Never restart an idle engine or save into a different connection after a restore. */
    fun saveSettingsIfReady(name: String, connection: FcitxConnection) {
        FcitxApplication.getInstance().coroutineScope.launch(Dispatchers.IO) {
            lock.withLock {
                if (clients[name] !== connection || !realFcitx.isReady) return@withLock
                val permit = restorePause.tryEnterCall() ?: return@withLock
                try {
                    runBlocking { realFcitx.save() }
                } finally {
                    permit.close()
                }
            }
        }
    }

    suspend fun pauseIfOnlyClient(name: String, stillIdle: () -> Boolean) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                Timber.d("Idle engine: ready=${realFcitx.isReady}, clients=${clients.size}, idle=${stillIdle()}")
                if (restorePause.allowsStartup() && stillIdle() && clients.keys == setOf(name) && realFcitx.isReady) {
                    // Both native save and stop are serialized with startup/disconnect.
                    // This runs on IO, never Main, and never uses runOnReady.
                    runBlocking { realFcitx.save() }
                    // Input may have resumed while native save was executing.
                    if (stillIdle() && realFcitx.isReady) {
                        Timber.i("Idle input: releasing native engine")
                        realFcitx.stop()
                    }
                }
            }
        }
    }

    /**
     * Restart fcitx instance while keep the clients connected
     */
    fun restartFcitx() = lock.withLock {
        if (!restorePause.allowsStartup()) return@withLock
        val id = RESTART_ID++
        NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_penguin)
            .setContentTitle(appContext.getString(R.string.app_name))
            .setContentText(appContext.getString(R.string.restarting_fcitx))
            .setOngoing(true)
            .setProgress(100, 0, true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build().let { appContext.notificationManager.notify(id, it) }
        realFcitx.stop()
        realFcitx.start()
        FcitxApplication.getInstance().coroutineScope.launch {
            // cancel notification on ready
            realFcitx.lifecycle.whenReady {
                appContext.notificationManager.cancel(id)
            }
        }
    }

    /**
     * Stop fcitx instance regardless of connected clients.
     * Should only be used before importing user configuration files,
     * then the App must be restarted as soon as possible.
     *
     * This method blocks until fully stopped.
     */
    fun stopFcitx() = lock.withLock {
        check(restorePause.allowsStartup()) { "已有恢复停机任务，不能由其它入口接管" }
        realFcitx.stop()
    }

    /**
     * Start fcitx instance.
     * Should only be used when it has been stopped **AND** user data importing failed.
     */
    fun startFcitx() = lock.withLock {
        if (!restorePause.allowsStartup()) return@withLock
        realFcitx.start()
    }

    /**
     * IO-only, called outside runOnReady/runIfReady/native call bodies: waiting
     * for one's own call permit would deadlock. Do not nest ready operations
     * inside each other across a restore boundary. This pauses only native work.
     */
    fun pauseNativeForRestore(): NativeRestorePause.Lease {
        check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            "恢复停机必须在后台线程执行"
        }
        val pending = lock.withLock {
            restorePause.reserve().also { restoreAvailable.value = false }
        }
        return pending.awaitStopped()
    }

    /** Call only after verified commit/rollback; errors deliberately retain the pause. */
    fun resumeNativeAfterRestore(lease: NativeRestorePause.Lease) = lock.withLock {
        restorePause.releaseAfterVerification(lease)
        try { if (clients.isNotEmpty()) realFcitx.start() }
        finally { restoreAvailable.value = true }
    }

    init {
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                appContext.getText(R.string.app_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = CHANNEL_ID }
            appContext.notificationManager.createNotificationChannel(channel)

        }
    }

    /**
     * Reuse a connection for remote service
     */
    fun getFirstConnectionOrNull() = lock.withLock { clients.firstNotNullOfOrNull { it.value } }


    private const val CHANNEL_ID = "fcitx-daemon"
    private var RESTART_ID = 0

}
