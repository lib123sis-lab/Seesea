// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.fcitx.fcitx5.android.BuildConfig

internal class UpdateInstalledReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runCatching { UpdateDownloads.cleanInstalled(context.applicationContext) }
            } finally {
                pending.finish()
            }
        }
    }
}

/** Only completed patches are public. Range maps and the installable APK stay private. */
internal object UpdateDownloads {
    private const val PATH = "Download/Seesea/"
    private val apk = Regex("[a-f0-9]{64}\\.apk")
    private val patch = Regex("Seesea-([1-9][0-9]{0,9})-([a-f0-9]{64})-[a-f0-9]{32}\\.delta")
    private fun records(context: Context) = context.getSharedPreferences("update_downloads", Context.MODE_PRIVATE)

    fun installedPatch(name: String, code: Int): Boolean =
        patch.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()?.let { it <= code } == true

    @Suppress("DEPRECATION")
    private fun legacy() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Seesea")

    private fun owned(context: Context, name: String, uri: Uri): Boolean {
        if (!patch.matches(name)) return false
        if (uri.scheme == "file") {
            val file = File(legacy(), name)
            return uri == Uri.fromFile(file) && file.canonicalFile == file.absoluteFile && file.isFile
        }
        if (Build.VERSION.SDK_INT < 29 || uri.authority != MediaStore.AUTHORITY || uri.scheme != "content") return false
        val columns = arrayOf(MediaColumns.DISPLAY_NAME, MediaColumns.RELATIVE_PATH, MediaColumns.OWNER_PACKAGE_NAME)
        return context.contentResolver.query(uri, columns, null, null, null)?.use {
            it.moveToFirst() && it.getString(0) == name && it.getString(1) == PATH && it.getString(2) == context.packageName
        } == true
    }

    private fun remove(context: Context, uri: Uri): Boolean = if (uri.scheme == "file")
        File(requireNotNull(uri.path)).delete() else context.contentResolver.delete(uri, null, null) == 1

    suspend fun find(context: Context, code: Int, sha: String): Uri? {
        for ((name, value) in records(context).all) {
            if (!name.startsWith("Seesea-$code-$sha-") || value !is String) continue
            val uri = Uri.parse(value)
            if (owned(context, name, uri) && UpdatePlan.streamHash(open(context, uri)) == sha) return uri
        }
        return null
    }

    fun open(context: Context, uri: Uri): InputStream =
        checkNotNull(context.contentResolver.openInputStream(uri))

    suspend fun publish(context: Context, code: Int, sha: String, file: File): Uri {
        val name = "Seesea-$code-$sha-" + UUID.randomUUID().toString().replace("-", "") + ".delta"
        require(patch.matches(name))
        val resolver = context.contentResolver
        val uri = if (Build.VERSION.SDK_INT >= 29) {
            checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaColumns.DISPLAY_NAME, name)
                put(MediaColumns.RELATIVE_PATH, PATH)
                put(MediaColumns.MIME_TYPE, "application/octet-stream")
                put(MediaColumns.IS_PENDING, 1)
            }))
        } else {
            check(context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED)
            val folder = legacy()
            check(folder.isDirectory || folder.mkdirs())
            val created = File(folder, name)
            check(created.createNewFile())
            Uri.fromFile(created)
        }
        var saved = false
        try {
            checkNotNull(resolver.openOutputStream(uri)).use { out ->
                file.inputStream().use { input ->
                    val buffer = ByteArray(131072)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                    }
                }
            }
            check(UpdatePlan.streamHash(open(context, uri)) == sha)
            check(records(context).edit().putString(name, uri.toString()).commit())
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }
                check(resolver.update(uri, values, null, null) == 1)
            }
            saved = true
            return uri
        } finally {
            if (!saved) runCatching { remove(context, uri) }
        }
    }

    // Installation may be cancelled. Never retire a future package merely because the installer opened.
    @Suppress("DEPRECATION")
    suspend fun cleanInstalled(context: Context) = ApkTransfer.lock.withLock {
        val installed = BuildConfig.VERSION_CODE
        val dir = File(context.cacheDir, "updates")
        dir.listFiles()?.filter { apk.matches(it.name) }?.forEach { file ->
            val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
            if (info?.packageName == context.packageName && info.versionCode <= installed) file.delete()
        }
        val prefs = records(context)
        for ((name, value) in prefs.all) {
            if (!installedPatch(name, installed) || value !is String) continue
            runCatching {
                val uri = Uri.parse(value)
                if (owned(context, name, uri)) {
                    val expected = patch.matchEntire(name)!!.groupValues[2]
                    if (UpdatePlan.streamHash(open(context, uri)) == expected && !remove(context, uri)) return@runCatching
                }
                prefs.edit().remove(name).apply()
            }
        }
    }
}
