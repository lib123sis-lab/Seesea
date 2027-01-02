/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.localsend

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.fcitx.fcitx5.android.R
import timber.log.Timber
import java.io.File

/**
 * Posts the "files received" notification once a LocalSend session finished receiving.
 *
 * One session can contain several `/upload` requests, so [notifyReceived] takes the whole batch:
 * a single file is named by the notification text, multiple files get a count title and show the
 * first three names in the expanded notification (the tap still opens the first file).
 *
 * The notification id is derived from the session id, so a later session never overwrites an
 * earlier notification that the user has not opened yet.
 */
internal object ReceivedFileNotifier {

    private const val CHANNEL_ID = "localsend-received-files"
    private const val NOTIFICATION_ID = 7410
    private const val PERMISSION_PREFS = "localsend-notifications"
    private const val PERMISSION_ASKED = "post-notifications-asked"

    /**
     * Shared with [ReceivedFileOpenReceiver]'s tap target. Exposed so a JVM test can assert that
     * `FLAG_IMMUTABLE` is part of the flags (a mutable PendingIntent is a security warning).
     */
    internal const val OPEN_PENDING_INTENT_FLAGS =
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    /** Called from a server worker thread; safe to call from any thread. */
    fun notifyReceived(context: Context, sessionId: String, files: List<File>) {
        if (files.isEmpty()) return
        try {
            if (needsNotificationPermission(context)) {
                val prefs = context.getSharedPreferences(PERMISSION_PREFS, Context.MODE_PRIVATE)
                if (!prefs.getBoolean(PERMISSION_ASKED, false) &&
                    ReceivedFileNotificationPermissionActivity.request(context, sessionId, files)
                ) {
                    // Ask once per install; the user can still enable notifications in Settings.
                    prefs.edit().putBoolean(PERMISSION_ASKED, true).apply()
                }
                return
            }
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return
            ensureChannel(context)
            val text = ReceivedFilesText.of(files.map { it.name })
            val title = context.getString(text.titleRes, *text.titleArgs.toTypedArray())
            val body = context.getString(text.textRes, *text.textArgs.toTypedArray()) + " · " +
                if (files.any { it.exists() }) context.getString(R.string.receive_private)
                else ReceivedDownloads.label(context)
            val open = if (files.none { it.exists() }) PendingIntent.getActivity(
                context, notificationId(sessionId), ReceivedDownloads.folderIntent(context), OPEN_PENDING_INTENT_FLAGS
            ) else PendingIntent.getBroadcast(
                context,
                notificationId(sessionId),
                ReceivedFileOpenReceiver.intent(context, files.first().absolutePath),
                OPEN_PENDING_INTENT_FLAGS
            )
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_penguin)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
            if (files.size > 1) {
                val inbox = NotificationCompat.InboxStyle()
                    .setBigContentTitle(title)
                text.lines.forEach { inbox.addLine(it) }
                builder.setStyle(inbox)
            } else {
                builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
            }
            manager.notify(notificationId(sessionId), builder.build())
        } catch (denied: SecurityException) {
            Timber.tag(TAG).w(denied, "received-files notification permission revoked")
        } catch (error: Exception) {
            Timber.tag(TAG).w(error, "cannot post received-files notification")
        }
    }

    /** Stable per-session notification id: a new session must not replace an unread notification. */
    internal fun notificationId(sessionId: String): Int =
        NOTIFICATION_ID + (sessionId.hashCode() and 0x7FF)

    private fun needsNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        // Recreate on every post so the channel name follows a locale change.
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.i18n_link_received_channel),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.i18n_link_received_channel_description)
            }
        )
    }

    private const val TAG = "ReceivedFileNotifier"
}

/**
 * Pure text composition for [ReceivedFileNotifier]; kept free of Android context so it is covered
 * by JVM unit tests.
 */
internal data class ReceivedFilesText(
    @StringRes val titleRes: Int,
    val titleArgs: List<Any>,
    @StringRes val textRes: Int,
    val textArgs: List<Any>,
    val lines: List<String>
) {
    /** Backwards-compatible alias for the body arguments used by the original test suite. */
    val args: List<Any> get() = textArgs

    companion object {
        private const val MAX_LISTED_FILES = 3

        fun of(fileNames: List<String>): ReceivedFilesText =
            if (fileNames.size <= 1) {
                ReceivedFilesText(
                    titleRes = R.string.i18n_link_received_files_title,
                    titleArgs = emptyList(),
                    textRes = R.string.i18n_link_received_files_single,
                    textArgs = listOf(fileNames.firstOrNull().orEmpty()),
                    lines = listOf(fileNames.firstOrNull().orEmpty())
                )
            } else {
                ReceivedFilesText(
                    titleRes = R.string.i18n_link_received_files_count,
                    titleArgs = listOf(fileNames.size),
                    textRes = R.string.i18n_link_received_files_total,
                    textArgs = listOf(fileNames.size),
                    lines = fileNames.take(MAX_LISTED_FILES)
                )
            }
    }
}
