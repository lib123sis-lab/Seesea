// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.fcitx.fcitx5.android.R

internal fun TransferRate.label(context: Context, index: Int, bytes: Long, total: Long): String {
    val rate = sample(index, bytes, total, android.os.SystemClock.elapsedRealtime()) ?: return ""
    return context.getString(
        R.string.nearby_transfer_rate,
        android.text.format.Formatter.formatShortFileSize(context, rate.bytesPerSecond),
        android.text.format.DateUtils.formatElapsedTime(rate.secondsLeft)
    )
}

internal object TransferProgressNotification {
    private const val CHANNEL = "localsend-transfer-progress"
    private const val ID = 7480

    private val rates = linkedMapOf<String, TransferRate>()

    fun update(
        context: Context,
        tag: String,
        sending: Boolean,
        bytes: Long,
        total: Long,
        success: Boolean? = null,
        detail: String? = null,
    ) {
        val meter = synchronized(rates) {
            if (success != null || detail != null) {
                rates.remove(tag)
                null
            } else {
                val rate = rates.getOrPut(tag) { TransferRate() }
                if (rates.size > 32) rates.remove(rates.keys.first())
                rate
            }
        }
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) return
            if (!manager.areNotificationsEnabled()) return
            if (Build.VERSION.SDK_INT >= 26) {
                context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                    NotificationChannel(CHANNEL, context.getString(R.string.localsend_transfer_channel), NotificationManager.IMPORTANCE_LOW)
                )
            }
            val title = when (success) {
                true -> if (sending) R.string.localsend_transfer_sent else R.string.localsend_transfer_received
                false -> R.string.localsend_transfer_failed
                null -> if (sending) R.string.localsend_transfer_sending else R.string.localsend_transfer_receiving
            }
            val builder = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_penguin)
                .setContentTitle(context.getString(title))
                .setOnlyAlertOnce(true)
                .setOngoing(success == null)
                .setAutoCancel(success != null)
            if (success == null && detail != null) {
                builder.setProgress(0, 0, true).setContentText(detail)
            } else if (success == null) {
                val percent = if (total > 0) (bytes.toDouble() * 100 / total).toInt().coerceIn(0, 100) else 0
                builder.setProgress(100, percent, total <= 0)
                if (total > 0) builder.setContentText(
                    context.getString(R.string.localsend_transfer_percent, percent) +
                        meter?.label(context, 0, bytes, total).orEmpty()
                )
            } else if (!detail.isNullOrBlank()) {
                builder.setContentText(detail)
            }
            manager.notify(tag, ID, builder.build())
        }
    }
}
