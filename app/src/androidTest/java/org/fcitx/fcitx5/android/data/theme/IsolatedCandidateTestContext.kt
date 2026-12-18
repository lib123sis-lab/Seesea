// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Build
import java.io.File
import java.util.UUID

/** Redirects the real stores to a unique target-UID cache directory and preference namespace. */
internal class IsolatedCandidateTestContext(private val target: Context) : ContextWrapper(target), AutoCloseable {
    private val id = UUID.randomUUID().toString()
    private val directory = File(target.cacheDir, "candidate-test-$id")
    private val preferences = linkedMapOf<String, SharedPreferences>()

    init {
        check(target.cacheDir.isDirectory || target.cacheDir.mkdirs())
        check(directory.mkdir()) { "Unable to create isolated candidate test directory" }
    }

    override fun getFilesDir(): File = directory
    override fun getCacheDir(): File = directory
    override fun getNoBackupFilesDir(): File = directory

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        val isolatedName = "candidate-test-$id-${preferences.size}"
        return preferences.getOrPut(name) { target.getSharedPreferences(isolatedName, mode) }
    }

    override fun close() {
        var cleaned = true
        preferences.values.forEach { if (!it.edit().clear().commit()) cleaned = false }
        val preferenceDir = File(target.applicationInfo.dataDir, "shared_prefs")
        preferences.keys.forEachIndexed { index, _ ->
            val isolatedName = "candidate-test-$id-$index"
            if (Build.VERSION.SDK_INT >= 24) target.deleteSharedPreferences(isolatedName)
            else {
                File(preferenceDir, "$isolatedName.xml").delete()
                File(preferenceDir, "$isolatedName.xml.bak").delete()
            }
            if (File(preferenceDir, "$isolatedName.xml").exists()) cleaned = false
            if (File(preferenceDir, "$isolatedName.xml.bak").exists()) cleaned = false
        }
        if (!directory.deleteRecursively() || directory.exists()) cleaned = false
        check(cleaned) { "Failed to clean isolated candidate test data" }
    }
}
