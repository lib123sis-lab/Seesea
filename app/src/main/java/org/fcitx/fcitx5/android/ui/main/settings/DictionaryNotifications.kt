/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.fragment.app.Fragment
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.utils.notificationManager

internal fun Fragment.createDictionaryChannel(channelId: String, @StringRes title: Int) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val channel = NotificationChannel(channelId, getText(title), NotificationManager.IMPORTANCE_HIGH)
    channel.description = channelId
    requireContext().notificationManager.createNotificationChannel(channel)
}

internal fun Fragment.dictionaryProgress(
    ctx: Context,
    channelId: String,
    @StringRes title: Int,
    importing: String? = null
) = NotificationCompat.Builder(ctx, channelId)
    .setSmallIcon(R.drawable.ic_baseline_library_books_24)
    .setContentTitle(getString(title))
    .setContentText(if (importing == null) getString(R.string.reloading) else "${getString(R.string.importing)} $importing")
    .setOngoing(true)
    .setProgress(100, 0, true)
    .setPriority(NotificationCompat.PRIORITY_HIGH)
    .build()
