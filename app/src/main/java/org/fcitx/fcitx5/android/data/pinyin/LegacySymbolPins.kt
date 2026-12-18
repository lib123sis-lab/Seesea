// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File

/** Old versions appended these four lines as a group without recording their origin. */
internal object LegacySymbolPins {
    private val shipped = setOf("shuangyinhao,1=“”", "syh,1=“”", "gantanhao,1=！", "gth,1=！")

    fun cleaned(text: String): String {
        val lines = text.lineSequence().toList()
        // Native saves can reorder the file. Only migrate an intact, unique signature.
        if (!shipped.all { row -> lines.count { it == row } == 1 }) return text
        val records = Regex("""(?m)^[^\r\n]+(?:\r?\n|$)""")
        return records.replace(text) { if (it.value.trimEnd('\r', '\n') in shipped) "" else it.value }
    }

    @Synchronized
    fun migrate(context: Context) {
        val prefs = context.getSharedPreferences("phrase-migrations", Context.MODE_PRIVATE)
        val done = "retired-symbol-seed-v1"
        if (prefs.getBoolean(done, false)) return
        runCatching {
            val data = context.getExternalFilesDir("data") ?: return
            val file = File(data, "pinyin/customphrase")
            val atomic = AtomicFile(file)
            if (file.isFile || File(file.path + ".bak").exists()) {
                val before = atomic.readFully().decodeToString(throwOnInvalidSequence = true)
                val after = cleaned(before)
                if (before != after) {
                    val stream = atomic.startWrite()
                    try {
                        stream.write(after.toByteArray())
                        atomic.finishWrite(stream)
                    } catch (failure: Throwable) {
                        atomic.failWrite(stream)
                        throw failure
                    }
                }
            }
            prefs.edit().putBoolean(done, true).apply()
        }.onFailure { Log.w("LegacySymbolPins", "Unable to retire old defaults", it) }
    }
}
