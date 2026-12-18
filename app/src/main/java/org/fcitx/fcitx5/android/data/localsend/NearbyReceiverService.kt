// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.fcitx.fcitx5.android.R
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** User-started listener. No clipboard monitoring, automatic acceptance or background polling. */
class NearbyReceiverService : Service() {
    private class Request {
        val id = UUID.randomUUID().toString()
        val answer = ArrayBlockingQueue<Boolean>(1)
    }
    private val pending = AtomicReference<Request?>()
    private val notifications by lazy { requireNotNull(getSystemService(NotificationManager::class.java)) }
    @Volatile private var active = false

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!LocalSendSettings.allowed(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            START -> {
                if (!available(this)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (Build.VERSION.SDK_INT >= 26) {
                    notifications.createNotificationChannel(NotificationChannel(
                        LISTEN, getString(R.string.nearby_listening), NotificationManager.IMPORTANCE_LOW))
                    notifications.createNotificationChannel(NotificationChannel(
                        ASK, getString(R.string.nearby_request), NotificationManager.IMPORTANCE_HIGH))
                }
                val ongoing = NotificationCompat.Builder(this, LISTEN)
                    .setSmallIcon(R.drawable.ic_stat_penguin)
                    .setContentTitle(getString(R.string.nearby_listening))
                    .setContentText(getString(R.string.nearby_background))
                    .setOnlyAlertOnce(true).setOngoing(true)
                    .addAction(0, getString(R.string.nearby_stop), action(STOP))
                    .setDeleteIntent(action(STOP))
                    .build()
                runCatching {
                    startForeground(LISTEN_ID, ongoing)
                    if (!active) {
                        active = true
                        LocalSendService.startFor(this, this, ::confirm) { started ->
                            if (active && !started) stopSelf()
                        }
                    }
                }.onFailure { stopSelf() }
            }
            STOP -> stopSelf()
            ACCEPT, DENY -> {
                pending.get()?.takeIf { it.id == intent.getStringExtra(TICKET) }
                    ?.answer?.offer(intent.action == ACCEPT)
                if (!active) stopSelf()
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun action(command: String, request: Request? = null): PendingIntent {
        val intent = Intent(this, NearbyReceiverService::class.java).setAction(command)
        if (request != null) {
            intent.data = android.net.Uri.parse("seesea://request/${request.id}")
            intent.putExtra(TICKET, request.id)
        }
        return PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    /** Only a network worker waits for approval. Stale notification actions carry a different ID. */
    private fun confirm(offer: LocalSendServer.Incoming): Boolean {
        val request = Request()
        if (!active || !available(this) || !pending.compareAndSet(null, request)) return false
        try {
            val sender = listOf(offer.alias.take(60), offer.host).filter(String::isNotBlank).joinToString(" · ")
            val fileCount = offer.files.size
            val detail = if (offer.text != null) getString(R.string.nearby_text) else
                offer.files.take(4).joinToString("\n") {
                    "${it.fileName.take(100)} · ${Formatter.formatShortFileSize(this, it.size)}"
                }
            val message = getString(R.string.nearby_from, sender, detail)
            val label = if (offer.text != null) getString(R.string.nearby_copy)
                else getString(R.string.nearby_accept, fileCount)
            val notice = NotificationCompat.Builder(this, ASK)
                .setSmallIcon(R.drawable.ic_stat_penguin)
                .setContentTitle(getString(R.string.nearby_request))
                .setContentText(sender).setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setTimeoutAfter(25_000)
                .setDeleteIntent(action(DENY, request))
                .addAction(0, getString(R.string.nearby_reject), action(DENY, request))
                .addAction(NotificationCompat.Action.Builder(0, label, action(ACCEPT, request))
                    .setAuthenticationRequired(true).build())
                .build()
            if (!active || !LocalSendSettings.allowed(this)) return false
            notifications.notify(ASK_ID, notice)
            return request.answer.poll(25, TimeUnit.SECONDS) == true && active && LocalSendSettings.allowed(this)
        } finally {
            notifications.cancel(ASK_ID)
            pending.compareAndSet(request, null)
        }
    }

    override fun onDestroy() {
        active = false
        pending.get()?.answer?.offer(false)
        notifications.cancel(ASK_ID)
        LocalSendService.leaveIfStarted(this)
        super.onDestroy()
    }

    companion object {
        private const val START = "nearby.listen"
        private const val STOP = "nearby.stop"
        private const val ACCEPT = "nearby.accept"
        private const val DENY = "nearby.deny"
        private const val TICKET = "request"
        private const val LISTEN = "nearby_listener"
        private const val ASK = "nearby_requests"
        private const val LISTEN_ID = 0x5681
        private const val ASK_ID = 0x5682

        fun available(context: Context): Boolean =
            (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED) && NotificationManagerCompat.from(context).areNotificationsEnabled()

        fun begin(context: Context) {
            if (LocalSendSettings.allowed(context) && available(context)) runCatching {
                ContextCompat.startForegroundService(context,
                    Intent(context, NearbyReceiverService::class.java).setAction(START))
            }
        }
    }
}
