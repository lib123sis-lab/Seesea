// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import org.fcitx.fcitx5.android.R

internal class VoiceCaptureNotification(private val service: FcitxInputMethodService) {
    private var voiceForeground = false
    fun beginVoiceCaptureForeground() {
        if (voiceForeground) return
        if (Build.VERSION.SDK_INT >= 26) service.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("voice-capture", "语音输入", NotificationManager.IMPORTANCE_LOW))
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(service, "voice-capture") else Notification.Builder(service)
        val notification = builder.setSmallIcon(R.drawable.ic_stat_penguin)
            .setContentTitle("正在语音输入").setContentText("点停止录音或收起键盘即可结束")
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) service.startForeground(7301, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else service.startForeground(7301, notification)
        voiceForeground = true
    }

    fun endVoiceCaptureForeground() {
        if (!voiceForeground) return
        if (Build.VERSION.SDK_INT >= 24) service.stopForeground(android.app.Service.STOP_FOREGROUND_REMOVE) else service.stopForeground(true)
        voiceForeground = false
    }

}
