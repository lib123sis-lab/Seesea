/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.probe

import android.app.Activity
import android.os.Bundle
import android.app.usage.StorageStatsManager
import android.os.Process
import android.os.SystemClock
import android.os.storage.StorageManager
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import org.fcitx.fcitx5.android.input.voice.SherpaVoiceModels

/**
 * Debug-only entry point used to reproduce native voice-model failures from adb:
 *
 * ```
 * adb shell am start -n org.fcitx.fcitx5.android.debug/org.fcitx.fcitx5.android.probe.VoiceModelProbeActivity \
 *     --es lang cn-hq
 * ```
 *
 * The activity runs in the same process as the IME, so a SIGSEGV here is the same crash users see
 * when tapping the microphone. The result (and any thrown error) is printed under the `VoiceProbe`
 * tag and rendered on screen, which lets us iterate on the recognizer config without guessing.
 */
class VoiceModelProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val lang = intent.getStringExtra("lang") ?: SherpaVoiceModels.CHINESE_HQ
        val text = TextView(this).apply {
            textSize = 16f
            setPadding(32, 64, 32, 32)
            text = "probing $lang ..."
        }
        setContentView(ScrollView(this).apply { addView(text) })
        runCatching {
            val stats = getSystemService(StorageStatsManager::class.java).queryStatsForPackage(
                StorageManager.UUID_DEFAULT, packageName, Process.myUserHandle(),
            )
            Log.i(
                "VoiceProbe",
                "stats app=${stats.appBytes} data=${stats.dataBytes} cache=${stats.cacheBytes}",
            )
        }.onFailure { Log.w("VoiceProbe", "stats failed", it) }
        // 「组件数据被算成缓存」排查：Android 统计同时覆盖普通存储与设备加密存储（user_de），
        // 后者 run-as 看不到；把两侧目录的实测体积打出来才能判断 546MB 到底在哪一套里。
        runCatching {
            fun sizeOf(directory: java.io.File?): Long {
                if (directory == null || !directory.exists()) return 0L
                return directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            }
            fun report(tag: String, ctx: android.content.Context) {
                Log.i(
                    "VoiceProbe",
                    "$tag files=${sizeOf(ctx.filesDir)} cache=${sizeOf(ctx.cacheDir)} " +
                        "filesPath=${ctx.filesDir}",
                )
            }
            report("ce", this)
            if (android.os.Build.VERSION.SDK_INT >= 24) {
                report("de", createDeviceProtectedStorageContext())
            }
            Log.i("VoiceProbe", "externalFiles=${sizeOf(getExternalFilesDir(null))} " +
                "externalCache=${sizeOf(externalCacheDir)}")
        }.onFailure { Log.w("VoiceProbe", "dir sizes failed", it) }
        Thread {
            val started = SystemClock.elapsedRealtime()
            val loaded = runCatching { SherpaVoiceModels.createRecognizer(this, lang) }
            val elapsed = SystemClock.elapsedRealtime() - started
            val line = "load=$lang ok=${loaded.isSuccess} ms=$elapsed " +
                "err=${loaded.exceptionOrNull()?.javaClass?.simpleName}:${loaded.exceptionOrNull()?.message}"
            Log.i("VoiceProbe", line)
            loaded.getOrNull()?.release()
            runOnUiThread { text.text = line }
        }.start()
    }
}
