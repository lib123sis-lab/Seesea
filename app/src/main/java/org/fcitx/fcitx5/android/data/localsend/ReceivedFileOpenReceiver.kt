/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.localsend

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import android.widget.Toast
import org.fcitx.fcitx5.android.R
import timber.log.Timber
import java.io.File

/**
 * Opens the folder containing a received LocalSend file when its notification is tapped.
 *
 * A notification cannot try fallbacks lazily, so the tap is routed through this receiver: it first
 * asks the system document provider for the app-specific `Android/data/<pkg>/files/received`
 * folder, then falls back to the app's own [org.fcitx.fcitx5.android.provider.FcitxDataProvider]
 * document tree, then to opening the file itself, then to the app's launcher and finally a Toast.
 */
class ReceivedFileOpenReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_OPEN) return
        val path = intent.getStringExtra(EXTRA_PATH) ?: return
        val app = context.applicationContext
        val file = File(path)
        val opened = runCatching {
            if (!file.exists()) { ReceivedDownloads.open(app); true } else openLocation(app, file)
        }
            .onFailure { Timber.tag(TAG).w(it, "cannot open received file location") }
            .getOrDefault(false)
        if (!opened) {
            Toast.makeText(
                app,
                app.getString(
                    R.string.i18n_link_received_open_failed,
                    ReceivedFileLocation.openFailureDirectory(path)
                ),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun openLocation(context: Context, file: File): Boolean {
        val externalFiles = context.getExternalFilesDir(null)
        val receivedDir = file.parentFile
        val storageRoot = externalFiles?.parentFile?.parentFile?.parentFile?.parentFile
        val candidates = mutableListOf<Intent>()

        // 1. System Files app: external storage document for the received folder.
        if (storageRoot != null && receivedDir != null && receivedDir.path.startsWith(storageRoot.path)) {
            val relativeDir = receivedDir.relativeTo(storageRoot).path
            candidates += documentIntent(externalStorageUri(relativeDir), MIME_DIRECTORY)
        }
        // 2. The app's own documents provider: same folder, always reachable by the Files app.
        // FcitxDataProvider ids are relative to the app's external files dir, so a bare "received"
        // would resolve outside the provider root and the open would silently fail.
        if (externalFiles != null && receivedDir != null && receivedDir.path.startsWith(externalFiles.path)) {
            val relativeDir = receivedDir.relativeTo(externalFiles).path
            candidates += documentIntent(
                ownProviderUri(context, ReceivedFileLocation.ownProviderDocumentId(relativeDir)),
                MIME_DIRECTORY
            )
        }
        // 3. Open the file itself with whatever viewer is installed.
        if (storageRoot != null && file.path.startsWith(storageRoot.path)) {
            val relative = file.relativeTo(storageRoot).path
            candidates += documentIntent(externalStorageUri(relative), mimeTypeOf(file))
        }
        if (externalFiles != null && file.path.startsWith(externalFiles.path)) {
            val relative = file.relativeTo(externalFiles).path
            candidates += documentIntent(
                ownProviderUri(context, ReceivedFileLocation.ownProviderDocumentId(relative)),
                mimeTypeOf(file)
            )
        }
        // 4. The app's own file entry (documents root) and finally the launcher.
        candidates += documentIntent(ownProviderUri(context, ReceivedFileLocation.OWN_PROVIDER_ROOT), MIME_DIRECTORY)
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            candidates += it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        for (candidate in candidates) {
            if (tryStart(context, candidate)) return true
        }
        return false
    }

    private fun tryStart(context: Context, intent: Intent): Boolean {
        if (intent.resolveActivity(context.packageManager) == null) return false
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun documentIntent(uri: Uri, mimeType: String): Intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun externalStorageUri(relativePath: String): Uri =
        DocumentsContract.buildDocumentUri(
            EXTERNAL_STORAGE_AUTHORITY,
            ReceivedFileLocation.documentId(relativePath)
        )

    private fun ownProviderUri(context: Context, relativePath: String): Uri =
        DocumentsContract.buildDocumentUri(context.packageName + ".provider", relativePath)

    private fun mimeTypeOf(file: File): String {
        val extension = file.extension.lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: MIME_WILDCARD
    }

    companion object {
        private const val TAG = "ReceivedFileOpenReceiver"
        internal const val ACTION_OPEN = org.fcitx.fcitx5.android.BuildConfig.APPLICATION_ID + ".localsend.OPEN_RECEIVED"
        private const val EXTRA_PATH = "org.fcitx.fcitx5.android.localsend.extra.PATH"
        private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
        private const val MIME_DIRECTORY = "vnd.android.document/directory"
        private const val MIME_WILDCARD = "*/*"

        /** Builds the tap target for the notification. */
        fun intent(context: Context, filePath: String): Intent =
            Intent(context, ReceivedFileOpenReceiver::class.java)
                .setAction(ACTION_OPEN)
                .putExtra(EXTRA_PATH, filePath)
    }
}

/** Pure helpers for building the document URI of a received file. */
internal object ReceivedFileLocation {
    const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    /**
     * Document id of the app-own provider root. `FcitxDataProvider` resolves ids relative to
     * `externalFilesDir`, whose own document id is `files`; anything else falls outside its root.
     */
    const val OWN_PROVIDER_ROOT = "files"

    /** `"primary:Android/data/<pkg>/files/received"` style document id. */
    fun documentId(relativePath: String): String = "primary:" + relativePath.trim('/')

    /**
     * Document id for the app's own provider. [relativePath] is relative to the external files
     * dir (`received`, `received/a.txt`, …); the provider root itself must stay exactly `files`,
     * not `files/`.
     */
    fun ownProviderDocumentId(relativePath: String): String {
        val trimmed = relativePath.trim('/')
        return if (trimmed.isEmpty()) OWN_PROVIDER_ROOT else "$OWN_PROVIDER_ROOT/$trimmed"
    }

    /** Directory shown in the "could not open" Toast (the file's parent, or the file itself). */
    fun openFailureDirectory(absolutePath: String): String {
        val trimmed = absolutePath.trimEnd('/', '\\')
        val index = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
        return if (index > 0) trimmed.substring(0, index) else absolutePath
    }

    /**
     * Path of [absolutePath] below [storageRoot], or null when it is outside that volume.
     * Kept as a pure string function so it can be unit-tested without file system access.
     */
    fun storageRelativePath(absolutePath: String, storageRoot: String): String? {
        val root = storageRoot.trimEnd('/')
        if (root.isEmpty()) return null
        return if (absolutePath.startsWith("$root/")) absolutePath.removePrefix("$root/") else null
    }
}
