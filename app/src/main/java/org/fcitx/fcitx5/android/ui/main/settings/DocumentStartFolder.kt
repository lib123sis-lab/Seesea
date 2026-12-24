// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.backup.AutoExportDownloads
import org.fcitx.fcitx5.android.data.backup.AutoExportPrefs
import java.io.File

/** A picker needs a document URI, even when the persisted permission is for a tree. */
internal suspend fun documentStartFolder(tree: Uri?): Uri? {
    if (Build.VERSION.SDK_INT < 26) return null
    if (tree != null) runCatching {
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    }.getOrNull()?.let { return it }
    return withContext(Dispatchers.IO) {
        // A new installation may not have published a backup or received a file yet.
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val folder = File(downloads, AutoExportDownloads.PATH.substringAfter('/'))
        val exists = runCatching { folder.isDirectory || folder.mkdirs() || folder.isDirectory }.getOrDefault(false)
        val path = if (exists) AutoExportDownloads.PATH else Environment.DIRECTORY_DOWNLOADS
        DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$path")
    }
}

internal object BackupDocument : ActivityResultContract<Intent, Uri?>() {
    override fun createIntent(context: Context, input: Intent) = input
    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        intent?.data?.takeIf { resultCode == Activity.RESULT_OK }

    suspend fun request(context: Context, fileName: String? = null): Intent {
        val folder = documentStartFolder(AutoExportPrefs.customDirectory(context))
        return Intent(if (fileName == null) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            if (fileName != null) putExtra(Intent.EXTRA_TITLE, fileName)
            if (Build.VERSION.SDK_INT >= 26 && folder != null) putExtra(DocumentsContract.EXTRA_INITIAL_URI, folder)
        }
    }
}
