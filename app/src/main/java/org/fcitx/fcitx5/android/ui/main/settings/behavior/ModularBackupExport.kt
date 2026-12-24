// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.net.Uri
import androidx.appcompat.app.AlertDialog
import android.os.Bundle
import org.fcitx.fcitx5.android.ui.main.settings.BackupDocument
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.backup.AndroidBackupCatalog
import org.fcitx.fcitx5.android.data.backup.BackupExportPreparation
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.backup.BackupModule
import org.fcitx.fcitx5.android.utils.iso8601UTCDateTime
import org.fcitx.fcitx5.android.utils.materialTextInput
import org.fcitx.fcitx5.android.utils.toast
import timber.log.Timber

/** Owns only export UI/cache. Restore remains a separate validated transaction. */
internal class ModularBackupExport(private val fragment: Fragment, private val saveNative: suspend () -> Unit) {
    private val applicationContext = fragment.requireContext().applicationContext
    private var pendingToken: String? = null
    private var loading: AlertDialog? = null
    private var busy = false
    private val launcher = fragment.registerForActivityResult(BackupDocument) { uri ->
        val token = pendingToken
        pendingToken = null
        if (token == null) {
            if (uri != null) fragment.context?.let { it.toast(it.getString(R.string.i18n_fix2_backup_session_expired)) }
        } else if (uri == null) discard(token) else copyToDocument(uri, token)
    }

    fun restore(state: Bundle?) {
        val token = state?.getString("modular-backup-export-token") ?: return
        pendingToken = runCatching { AndroidBackupCatalog.pendingArchive(applicationContext, token); token }.getOrNull()
    }
    fun save(state: Bundle) { pendingToken?.let { state.putString("modular-backup-export-token", it) } }
    fun closeUi() { loading?.dismiss(); loading = null }

    private fun discard(token: String) {
        fragment.lifecycleScope.launch(NonCancellable + Dispatchers.IO) {
            runCatching { AndroidBackupCatalog.discard(applicationContext, token) }.onFailure { Timber.w(it, "Backup cache retained after cleanup failure") }
        }
    }

    fun showModules() {
        if (busy || pendingToken != null) return
        val modules = setOf(BackupModule.USER_CONTENT, BackupModule.SETTINGS)
        // Keystore reads and peer lookups can take tens of milliseconds: keep them off the main
        // thread so opening the dialog stays instant (user report: export felt sluggish).
        prepare(modules, null)
    }

    private fun prepare(modules: Set<BackupModule>, syncSecrets: ByteArray?) {
        val context = fragment.requireContext()
        busy = true
        loading = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(context).setMessage(context.getString(R.string.i18n_fix2_backup_preparing)).setCancelable(false).show()
        fragment.lifecycleScope.launch {
            var prepared: BackupExportPreparation.Prepared? = null
            try {
                kotlinx.coroutines.yield()
                val operation = currentCoroutineContext()
                withContext(Dispatchers.IO) {
                    saveNative()
                    val sealed = syncSecrets ?: if (AndroidBackupCatalog.hasSyncPeers()){
                        AndroidBackupCatalog.sealedSyncSecrets(context)
                    } else null
                    prepared = AndroidBackupCatalog.prepare(context.applicationContext, modules, { operation.ensureActive() }, sealed)
                }
                operation.ensureActive()
                chooseSaveLocation(requireNotNull(prepared))
                prepared = null // The document result now owns the staged archive.
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                context.toast(context.getString(R.string.i18n_fix2_backup_prepare_failed, e.localizedMessage ?: context.getString(R.string.i18n_fix2_backup_retry)))
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    prepared?.let { runCatching { it.close() }.onFailure { error -> Timber.w(error, "Backup cache retained") } }
                }
                busy = false; loading?.dismiss(); loading = null
            }
        }
    }

    private suspend fun chooseSaveLocation(prepared: BackupExportPreparation.Prepared) {
        val token = prepared.archive.parentFile!!.name
        pendingToken = token
        try {
            // 98: the save-as name carries the device and app version so a user with several
            // backups can tell them apart in the system file picker.
            val device = (android.os.Build.MODEL ?: "android").replace(Regex("[^A-Za-z0-9._-]"), "-").take(24)
            val version = prepared.manifest.metadata.versionName.replace(Regex("[^A-Za-z0-9._-]"), "-").take(16)
            launcher.launch(BackupDocument.request(applicationContext,
                "fcitx5-user-data_${device}_v${version}_${iso8601UTCDateTime(prepared.manifest.metadata.exportedAt)}.zip"))
        } catch (error: Exception) {
            pendingToken = null
            throw error // prepare's finally closes the staged archive.
        }
    }

    private fun copyToDocument(uri: Uri, token: String) {
        val context = fragment.requireContext()
        busy = true
        loading = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(context).setMessage(context.getString(R.string.i18n_fix2_backup_writing)).setCancelable(false).show()
        fragment.lifecycleScope.launch {
            try {
                withContext(NonCancellable + Dispatchers.IO) {
                    val archive = AndroidBackupCatalog.pendingArchive(context.applicationContext, token)
                    archive.inputStream().use { input ->
                        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")) { context.getString(R.string.i18n_fix2_backup_open_failed) }.use { output -> input.copyTo(output) }
                    }
                }
                context.toast(context.getString(R.string.i18n_fix2_backup_saved))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                context.toast(context.getString(R.string.i18n_fix2_backup_export_failed, e.localizedMessage ?: context.getString(R.string.i18n_fix2_backup_retry)))
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { AndroidBackupCatalog.discard(context.applicationContext, token) }.onFailure { Timber.w(it, "Backup cache retained") }
                }
                busy = false; loading?.dismiss(); loading = null
            }
        }
    }
}
