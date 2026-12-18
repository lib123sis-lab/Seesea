// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import androidx.appcompat.app.AlertDialog
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.localsend.LocalSendServer
import org.fcitx.fcitx5.android.ui.common.glassDialogBuilder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** One visible prompt per foreground page. The HTTPS worker alone waits for the result. */
internal class TransferApproval(private val context: Context) {
    private val ui = Handler(Looper.getMainLooper())
    private val active = AtomicReference<ArrayBlockingQueue<Boolean>?>(null)
    @Volatile private var closed = false
    private var dialog: AlertDialog? = null

    fun close() {
        closed = true
        active.get()?.offer(false)
        dialog?.dismiss()
    }

    fun confirm(request: LocalSendServer.Incoming): Boolean {
        val reply = ArrayBlockingQueue<Boolean>(1)
        if (closed || !active.compareAndSet(null, reply)) return false
        ui.post {
            if (closed || active.get() !== reply) {
                reply.offer(false)
                return@post
            }
            runCatching {
                val detail = request.text?.take(500) ?: request.files.joinToString("\n") {
                    "${it.fileName.take(180)} · ${Formatter.formatShortFileSize(context, it.size)}"
                }
                val sender = listOf(request.alias.take(64), request.host).filter { it.isNotBlank() }.joinToString(" · ")
                val accept = if (request.text != null) context.getString(R.string.nearby_copy)
                    else context.getString(R.string.nearby_accept, request.files.size)
                dialog = glassDialogBuilder(context)
                    .setTitle(R.string.nearby_request)
                    .setMessage(context.getString(R.string.nearby_from, sender, detail))
                    .setNegativeButton(R.string.nearby_reject) { _, _ -> reply.offer(false) }
                    .setPositiveButton(accept) { _, _ -> reply.offer(true) }
                    .setOnCancelListener { reply.offer(false) }
                    .show()
            }.onFailure { reply.offer(false) }
        }
        return try {
            reply.poll(25, TimeUnit.SECONDS) == true && !closed
        } finally {
            ui.post {
                if (active.compareAndSet(reply, null)) {
                    dialog?.dismiss()
                    dialog = null
                }
            }
        }
    }
}
