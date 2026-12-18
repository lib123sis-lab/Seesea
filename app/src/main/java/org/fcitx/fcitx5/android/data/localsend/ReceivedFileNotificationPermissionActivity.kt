/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.localsend

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import org.fcitx.fcitx5.android.R
import timber.log.Timber
import java.io.File

/**
 * Asks for POST_NOTIFICATIONS the first time a LocalSend file batch arrives.
 *
 * The app deliberately does not add another permission prompt to the startup path: a user who
 * never receives files is never asked. On Android 13+ the system permission dialog needs an
 * Activity, so the notifier launches this transparent Activity and it reposts the pending batch
 * after the user answers. The Activity has no UI of its own and finishes immediately.
 */
class ReceivedFileNotificationPermissionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < 33 || hasPermission()) {
            repostAndFinish()
        } else if (savedInstanceState == null) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_CODE)
        } else {
            // Recreated after the system dialog was dismissed without a result: nothing to post.
            finish()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_CODE) {
            finish()
            return
        }
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            repostAndFinish()
        } else {
            Toast.makeText(this, R.string.i18n_link_received_files_permission_denied, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun repostAndFinish() {
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        val paths = intent.getStringArrayExtra(EXTRA_PATHS).orEmpty()
        if (paths.isNotEmpty()) {
            runCatching {
                ReceivedFileNotifier.notifyReceived(this, sessionId, paths.map { File(it) })
            }.onFailure { Timber.tag(TAG).w(it, "cannot repost received-files notification") }
        }
        finish()
    }

    private fun hasPermission(): Boolean =
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "ReceivedFilePermission"
        private const val REQUEST_CODE = 0x4E46
        private const val EXTRA_SESSION_ID = "org.fcitx.fcitx5.android.localsend.extra.SESSION_ID"
        private const val EXTRA_PATHS = "org.fcitx.fcitx5.android.localsend.extra.PATHS"

        /** Starts the permission Activity from the LocalSend worker thread. */
        fun request(context: Context, sessionId: String, files: List<File>): Boolean {
            val intent = Intent(context, ReceivedFileNotificationPermissionActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
                .putExtra(EXTRA_SESSION_ID, sessionId)
                .putExtra(EXTRA_PATHS, files.map { it.absolutePath }.toTypedArray())
            return runCatching { context.startActivity(intent) }
                .onFailure { Timber.tag(TAG).w(it, "cannot request notification permission") }
                .isSuccess
        }
    }
}
