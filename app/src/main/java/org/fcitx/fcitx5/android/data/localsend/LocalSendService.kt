// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend


import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.fcitx.fcitx5.android.R
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import timber.log.Timber

/**
 * Owns the LocalSend identity, HTTPS endpoint and multicast discovery for the current process.
 *
 * Peers are remembered by fingerprint, matching how LocalSend clients address each other.
 */
class LocalSendService private constructor(context: Context) {

    private val app = context.applicationContext
    private val identity = LocalSendIdentityStore(File(app.filesDir, "localsend")).loadOrCreate(
        "${Build.MANUFACTURER} ${Build.MODEL}".trim()
    )
    private val resumeSecret by lazy {
        val prefs = app.getSharedPreferences("localsend-resume", Context.MODE_PRIVATE)
        prefs.getString("secret", null) ?: LocalSendFingerprint.generate().takeIf {
            prefs.edit().putString("secret", it).commit()
        }
    }
    private val surfaces = linkedSetOf<Any>()
    @Volatile private var outgoing = LocalSendConnections()

    @Synchronized
    private fun shutdown() {
        surfaces.clear()
        approval = null
        confirmationOwner = null
        backgroundApproval = null
        outgoing.stop()
        stop()
        peers.clear()
        seenAt.clear()
    }
    @Volatile private var approval: ((LocalSendServer.Incoming) -> Boolean)? = null

    @Volatile private var backgroundApproval: ((LocalSendServer.Incoming) -> Boolean)? = null

    @Synchronized
    internal fun listen(owner: NearbyReceiverService, confirm: (LocalSendServer.Incoming) -> Boolean) {
        if (!LocalSendSettings.allowed(app)) return
        start()
        surfaces.add(owner)
        backgroundApproval = confirm
        discovery?.receiverOnly = surfaces.all { it is NearbyReceiverService }
        LocalSendSettings.visible = true
    }

    @Synchronized
    fun enter(owner: Any, confirm: ((LocalSendServer.Incoming) -> Boolean)? = null) {
        if (!LocalSendSettings.allowed(app)) return
        start()
        surfaces.add(owner)
        discovery?.receiverOnly = false
        if (confirm != null) {
            approval = confirm
            confirmationOwner = owner
        }
        LocalSendSettings.visible = true
        startScanning()
    }

    private var confirmationOwner: Any? = null

    @Synchronized
    fun leave(owner: Any) {
        if (confirmationOwner === owner) {
            confirmationOwner = null
            approval = null
        }
        if (owner is NearbyReceiverService) backgroundApproval = null
        surfaces.remove(owner)
        if (surfaces.none { it !is NearbyReceiverService }) {
            discovery?.receiverOnly = true
            scanner?.stop()
            scanner = null
        }
        if (surfaces.isEmpty()) {
            LocalSendSettings.visible = false
            stop()
            peers.clear()
            seenAt.clear()
        }
    }

    val self: LocalSendProtocol.Device
        get() = LocalSendProtocol.Device(
            alias = defaultAlias(),
            version = LocalSendProtocol.PROTOCOL_VERSION,
            deviceModel = Build.MODEL,
            deviceType = if (app.resources.configuration.smallestScreenWidthDp >= 600) "tablet" else "mobile",
            fingerprint = identity.fingerprint,
            // 端口必须报真实监听端口：53317 被占用时服务器会退到随机端口，若仍广播 53317，
            // 对端（尤其 iOS LocalSend）按广播里的地址回连会失败，表现为「它看不到我们」。
            port = server?.port?.takeIf { it > 0 } ?: LocalSendProtocol.DEFAULT_PORT,
            protocol = "https",
            host = "",
            announce = true,
            capabilities = listOf("text")
        )

    private val peers = ConcurrentHashMap<String, LocalSendProtocol.Device>()
    private val seenAt = ConcurrentHashMap<String, Long>()
    private val PEER_TTL_MS = 45_000L
    @Volatile private var server: LocalSendServer? = null
    private var discovery: LocalSendDiscovery? = null
    private var releaseNetworkObserver: (() -> Unit)? = null
    private var scanner: LocalSendScanner? = null
    val receivedDir: File get() = File(app.getExternalFilesDir(null) ?: app.filesDir, "received")

    @Synchronized
    private fun start(): Int {
        if (outgoing.stopped) outgoing = LocalSendConnections()
        val session = outgoing
        if (server?.port == 0) stop()
        val server = server ?: LocalSendServer(
            identity = identity,
            selfProvider = { self },
            receivedDir = receivedDir,
            onPeerRegistered = { registerCurrent(it, session) },
            confirm = { request ->
                !session.stopped && (approval ?: backgroundApproval)?.invoke(request) == true && !session.stopped
            },
            onReceiveProgress = { tag, bytes, total, success ->
                TransferProgressNotification.update(app, tag, false, bytes, total, success)
            },
            onStored = { batch, sender, file ->
                val size = file.length()
                val uri = runCatching { ReceivedDownloads.publish(app, file, keepOriginal = false) }
                    .onFailure { Timber.tag(TAG).w(it, "Received file retained in private storage") }
                    .getOrNull()
                LocalSendTransferLog.recordReceived(app, batch, sender, file, uri, size)
            },
            onFilesReceived = { sessionId, files ->
                // One LocalSend session = one notification: single file by name, several by count.
                // A failure to notify must never fail the upload that already succeeded.
                runCatching { ReceivedFileNotifier.notifyReceived(app, sessionId, files) }
                    .onFailure { Timber.tag(TAG).w(it, "localsend received notification failed") }
            },
            onTextReceived = { text, _ ->
                check(!session.stopped)
                val clipboard = requireNotNull(app.getSystemService(ClipboardManager::class.java))
                clipboard.setPrimaryClip(ClipData.newPlainText("LocalSend", text))
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(app, R.string.i18n_link_clipboard_received, Toast.LENGTH_SHORT).show()
                }
            },
        ).also {
            it.start(LocalSendProtocol.DEFAULT_PORT)
            this.server = it
        }
        val activeDiscovery = discovery ?: LocalSendDiscovery(
            self = { self.copy(port = server.port) },
            knownHosts = {
                prunePeers()
                peers.values.map { it.host }.filter { it.isNotBlank() }
            },
            onPeer = { device ->
                if (this.server !== server || !registerCurrent(device, session)) return@LocalSendDiscovery
                // Hotspots often drop inbound UDP, so tell the peer about us over TCP too:
                // the peer learns our device from this request and can then reach us over TCP.
                if (device.host.isNotBlank()) registerBack(device, server.port, session)
            }
        ).also {
            this.discovery = it
            val observed = it
            releaseNetworkObserver = LocalSendNetwork.observe(app) {
                transitions.execute {
                    synchronized(this@LocalSendService) {
                        if (discovery === observed && !session.stopped && LocalSendSettings.allowed(app)) {
                            observed.start()
                            observed.networkChanged()
                        }
                    }
                }
            }
        }
        // Idempotent while active. Retry a failed UDP bind on re-entry without
        // recreating the observer or interrupting an ongoing HTTPS transfer.
        activeDiscovery.start()
        return server.port
    }

    @Synchronized
    private fun stop() {
        scanner?.stop()
        scanner = null
        releaseNetworkObserver?.invoke()
        releaseNetworkObserver = null
        discovery?.stop()
        discovery = null
        server?.stop()
        server = null
    }

    @Synchronized
    private fun registerCurrent(device: LocalSendProtocol.Device, session: LocalSendConnections): Boolean {
        if (session.stopped || session !== outgoing || server == null) return false
        register(device)
        return true
    }

    @Synchronized
    fun register(device: LocalSendProtocol.Device) {
        if (device.fingerprint.equals(identity.fingerprint, ignoreCase = true)) return
        // A restarting peer regenerates its self-signed certificate, so the fingerprint changes
        // while host:port stays the same. Drop the stale entry, otherwise the old fingerprint
        // pins a certificate that no longer exists (fails with SSLHandshakeException).
        if (device.host.isNotBlank() && device.port > 0) {
            peers.entries.removeIf { (key, value) ->
                val superseded = key != device.fingerprint && value.host == device.host && value.port == device.port
                if (superseded) seenAt.remove(key)
                superseded
            }
        }
        peers[device.fingerprint] = device
        seenAt[device.fingerprint] = android.os.SystemClock.elapsedRealtime()
    }

    /** Forgets peers not seen for [PEER_TTL_MS]; they are usually restarted with a new certificate. */
    @Synchronized
    fun prunePeers(now: Long = android.os.SystemClock.elapsedRealtime()) {
        val stale = seenAt.entries.filter { now - it.value > PEER_TTL_MS }.map { it.key }
        for (key in stale) { peers.remove(key); seenAt.remove(key) }
    }

    private fun registerBack(device: LocalSendProtocol.Device, port: Int, session: LocalSendConnections) {
        Thread {
            runCatching {
                LocalSendClient(
                    host = device.host,
                    port = if (device.port > 0) device.port else LocalSendProtocol.DEFAULT_PORT,
                    protocol = device.protocol,
                    fingerprint = device.fingerprint,
                    identity = identity, connections = session
                ).register(self.copy(port = port))
            }.onFailure { Timber.tag(TAG).d(it, "LocalSend register-back failed") }
        }.apply { isDaemon = true }.start()
    }

    /** Inline text requires explicit approval, just like normal files. */
    internal fun sendTextResult(peer: LocalSendProtocol.Device, text: String): Result<Unit> {
        val session = outgoing
        if (session.stopped || !LocalSendSettings.allowed(app)) return Result.failure(java.io.IOException("Transfer stopped"))
        if (!LocalSendPeerPlatform.isIPhone(peer) && !LocalSendPeerPlatform.requiresTextFile(text)) return runCatching {
            val target = latest(peer)
            LocalSendClient(target.host, target.port, target.protocol, target.fingerprint, identity, session)
                .sendText(text, self)
        }
        return sendTextAsFile(peer, text, session)
    }

    // Discovery can refresh a dynamic port or Wi-Fi address while the picker is open.
    // Never swap a selected identity for a new certificate on the same host.
    private fun latest(peer: LocalSendProtocol.Device): LocalSendProtocol.Device =
        peers[peer.fingerprint]?.takeIf { it.host.isNotBlank() && it.port > 0 } ?: peer

    private fun sendTextAsFile(peer: LocalSendProtocol.Device, text: String, session: LocalSendConnections): Result<Unit> = runCatching {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        val staging = File(app.cacheDir, "localsend-out-" + java.util.UUID.randomUUID()).apply {
            check(mkdir()) { "Unable to stage clipboard file" }
        }
        val file = File(staging, LocalSendPeerPlatform.clipboardFileName(stamp))
        try {
            file.writeText(text, Charsets.UTF_8)
            val result = sendTransfer(peer, listOf(file), { _, _, _ -> }, record = false, session = session)
            if (result.sent <= 0) throw result.failure ?: java.io.IOException("peer rejected text file")
        } finally {
            runCatching { file.delete() }
            runCatching { staging.delete() }
        }
    }

    /** Re-announce the current identity and refresh visible devices. */
    @Synchronized
    fun refreshNearby() {
        if (surfaces.isEmpty() || !LocalSendSettings.allowed(app)) return
        discovery?.announce()
        startScanning()
    }

    private fun startScanning() {
        val server = server ?: return
        scanner?.stop()
        val session = outgoing
        scanner = LocalSendScanner(traceDir = null, onPeer = { device ->
            if (this.server !== server || !registerCurrent(device, session)) return@LocalSendScanner
            if (device.host.isNotBlank()) registerBack(device, server.port, session)
        }).also {
            runCatching { it.start() }
                .onFailure { error -> Timber.tag(TAG).w(error, "localsend scan failed to start") }
        }
    }

    fun peers(): List<LocalSendProtocol.Device> {
        if (!LocalSendSettings.allowed(app)) return emptyList()
        prunePeers()
        // M-07: with no network at all the discovery cache contains only stale entries; no
        // caller may show or use them as reachable peers.
        if (!LocalSendNetwork.isAvailable(app)) return emptyList()
        return peers.values.toList()
    }

    /**
     * M-07: peers that the home status card may count as online. The discovery cache alone is
     * not enough: while sync is off, every cached entry is invisible and the real count is zero.
     * Send/scan paths keep using [peers] and their own enable guards.
     */
    fun visiblePeers(): List<LocalSendProtocol.Device> {
        if (!LocalSendSettings.isEnabled(app)) return emptyList()
        return peers().filter { it.host.isNotBlank() && it.fingerprint.isNotBlank() }
    }

    fun port(): Int = server?.port ?: 0

    fun sendPicked(
        peer: LocalSendProtocol.Device,
        uris: List<android.net.Uri>,
        isCancelled: () -> Boolean = { false },
        onAwaitingApproval: () -> Unit = {},
        progress: (Int, Long, Long) -> Unit,
    ): LocalSendSender.Result {
        val session = outgoing
        fun cancelled() = isCancelled() || session.stopped
        if (!LocalSendSettings.allowed(app) || cancelled()) return LocalSendSender.Result(0, 0, true)
        val selection = LocalSendOutbox.stage(app, uris, ::cancelled)
        if (cancelled()) {
            LocalSendOutbox.cleanup(app, selection.files)
            return LocalSendSender.Result(0, 0, true)
        }
        return sendTransfer(peer, selection.files, { index, sent, total ->
            progress(selection.positions[index], sent, total)
        }, record = true, session = session, isCancelled = isCancelled, selection = selection, originals = uris, onAwaitingApproval = onAwaitingApproval)
    }

    private fun sendTransfer(
        peer: LocalSendProtocol.Device,
        files: List<File>,
        progress: (Int, Long, Long) -> Unit,
        record: Boolean,
        session: LocalSendConnections,
        isCancelled: () -> Boolean = { false },
        selection: LocalSendOutbox.Selection? = null,
        originals: List<android.net.Uri> = emptyList(),
        onAwaitingApproval: () -> Unit = {},
    ): LocalSendSender.Result {
        // 首次发送目标端（尤其 iPhone）通常还未被我们记录为「已信任」。如果在这里提前拦截，
        // 调用方只能看到「对方拒绝接收」，但实际请求根本没发出去。信任/确认交给对端的接受框。
        val tag = java.util.UUID.randomUUID().toString()
        val offsets = files.runningFold(0L) { total, file -> total + file.length() }
        val total = offsets.last()
        LocalSendOutbox.sweep(app)
        TransferProgressNotification.update(app, tag, true, 0, total,
            detail = app.getString(R.string.clipboard_sync_share_preparing))
        val pulse = TransferProgressPulse()
        var lastUpdate = android.os.SystemClock.elapsedRealtime()
        val sent = if (files.isEmpty()) LocalSendSender.Result(0, 0, false) else runCatching {
            LocalSendSender.send(
                peer = latest(peer),
                self = self,
                files = files,
                onAwaitingApproval = {
                    TransferProgressNotification.update(app, tag, true, 0, total,
                        detail = app.getString(R.string.nearby_confirm_wait))
                    onAwaitingApproval()
                },
                onProgress = { index, bytes, size ->
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (pulse.shouldReport(index, bytes, size, now)) progress(index, bytes, size)
                    if (bytes == size || now - lastUpdate >= 250) {
                        lastUpdate = now
                        TransferProgressNotification.update(app, tag, true, offsets[index] + bytes, total)
                    }
                },
                isCancelled = { session.stopped || isCancelled() },
                connections = session,
                identity = identity,
                resumeSecret = resumeSecret,
            )
        }.onFailure {
            Timber.tag(TAG).w("localsend send failed: %s", it.javaClass.simpleName)
        }.getOrElse {
            val reason = it.message?.takeIf(String::isNotBlank) ?: it::class.simpleName
            // Approval is per batch. Keep its typed error once, even for hundreds of files.
            LocalSendSender.Result(0, files.size, cancelled = false, failure = it).also { fallback ->
                fallback.files = files.map { file ->
                    LocalSendSender.FileResult(
                        LocalSendOutbox.displayName(file),
                        LocalSendSender.FileStatus.FAILED,
                        reason,
                    )
                }
            }
        }
        val result = selection?.merge(sent) ?: sent
        val sources = selection?.picks?.map { it.file } ?: files
        try {
            if (record) {
                runCatching { LocalSendTransferLog.recordSend(app, peer, sources, result, originals) }
                    .onFailure { Timber.tag(TAG).w(it, "localsend transfer record failed") }
            }
        } finally {
            // The picker copies every URI into the cache; whether the transfer succeeded, failed or
            // was cancelled, those copies must not stay behind. Only the `send-<ts>-` staging files
            // owned by the outbox are removed.
            LocalSendOutbox.cleanup(app, files)
        }
        TransferProgressNotification.update(
            app, tag, true, total, total,
            result.sent == sources.size && result.failed == 0 && !result.cancelled,
            detail = transferSummaryText(result),
        )
        return result
    }

    /** User-visible per-file tail for the final notification: failed names or the cancel state. */
    private fun transferSummaryText(result: LocalSendSender.Result): String? {
        if (result.files.isEmpty()) return null
        val failedNames = result.files
            .filter { it.status == LocalSendSender.FileStatus.FAILED }
            .map { it.name }
        return when {
            result.cancelled -> app.getString(
                R.string.i18n_link_history_cancelled,
                result.files.firstOrNull()?.name.orEmpty(),
            )
            failedNames.isNotEmpty() -> buildString {
                append(app.getString(R.string.i18n_link_send_partial, result.sent, result.failed))
                append(" · ")
                append(failedNames.take(3).joinToString(", "))
                if (failedNames.size > 3) append("…")
            }
            else -> app.getString(R.string.i18n_link_send_done, result.sent)
        }
    }

    private fun defaultAlias(): String {
        val configured = LocalSendSettings.alias(app)
        if (configured.isNotBlank()) return configured
        val model = Build.MODEL.ifBlank { "Android" }
        return model.take(24)
    }

    companion object {
        private const val TAG = "LocalSendService"

        @Volatile
        private var instance: LocalSendService? = null

        // Identity creation, TLS bind and multicast can block. Keep all UI owners in
        // one FIFO so closing a page during a cold start cannot leave it registered.
        private val transitions = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
            Thread(task, "Seesea-nearby").apply { isDaemon = true }
        }
        private val main = Handler(Looper.getMainLooper())

        internal fun startFor(
            context: Context, owner: Any,
            confirm: ((LocalSendServer.Incoming) -> Boolean)? = null,
            ready: (Boolean) -> Unit = {}
        ) {
            val app = context.applicationContext
            transitions.execute {
                val started = runCatching {
                    if (!LocalSendSettings.allowed(app)) return@runCatching false
                    val service = get(app)
                    if (owner is NearbyReceiverService) service.listen(owner, checkNotNull(confirm))
                    else service.enter(owner, confirm)
                    LocalSendSettings.isEnabled(app)
                }.onFailure { Timber.w(it, "Nearby startup failed") }.getOrDefault(false)
                main.post { ready(started) }
            }
        }

        internal fun disable() {
            transitions.execute { instance?.shutdown() }
        }

        internal fun leaveIfStarted(owner: Any) {
            transitions.execute { instance?.leave(owner) }
        }

        fun get(context: Context): LocalSendService =
            instance ?: synchronized(this) {
                instance ?: LocalSendService(context).also { instance = it }
            }
    }
}
