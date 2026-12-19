// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.webkit.MimeTypeMap
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.localsend.LocalSendTransferLog
import org.fcitx.fcitx5.android.data.localsend.LocalSendTransferLog.Status

internal class TransferHistoryPreference(context: Context) : Preference(context) {
    private var content: ((LinearLayout) -> Unit)? = null

    init {
        layoutResource = R.layout.hy_recent
        isPersistent = false
        isSelectable = false
    }

    fun render(bind: ((LinearLayout) -> Unit)?) {
        content = bind
        notifyChanged()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val body = holder.itemView as LinearLayout
        body.removeAllViews()
        content?.invoke(body)
    }

    companion object {
        fun addRow(body: LinearLayout, entry: LocalSendTransferLog.Entry, details: String,
                   onOpen: () -> Unit, onRetry: () -> Unit, onDelete: () -> Unit) {
            val ctx = body.context
            val row = android.view.LayoutInflater.from(ctx).inflate(R.layout.nearby_transfer_row, body, false)
            val retry = !entry.received && entry.status == Status.FAILED
            val label = when (entry.status) {
                Status.SUCCESS -> if (entry.received) R.string.history_received else R.string.history_sent
                Status.FAILED -> R.string.i18n_link_history_failed
                Status.CANCELLED -> R.string.i18n_link_history_cancelled
            }
            row.findViewById<TextView>(android.R.id.title).text = ctx.getString(label, entry.name)
            row.findViewById<TextView>(android.R.id.summary).text = details
            row.findViewById<View>(R.id.transfer_delete).setOnClickListener { onDelete() }
            row.findViewById<View>(R.id.transfer_retry).apply {
                visibility = if (retry) View.VISIBLE else View.GONE
                setOnClickListener { onRetry() }
            }
            if (entry.status == Status.SUCCESS) row.setOnClickListener { onOpen() }
            body.addView(row)
        }

        fun readable(context: Context, entry: LocalSendTransferLog.Entry): Uri? = runCatching {
            val uri = LocalSendTransferLog.fileUri(context, entry) ?: return null
            context.contentResolver.openFileDescriptor(uri, "r")?.use { uri }
        }.getOrNull()

        fun viewIntent(context: Context, entry: LocalSendTransferLog.Entry): Intent? {
            val uri = readable(context, entry) ?: return null
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                ?.takeUnless { it == "application/octet-stream" || it == "*/*" }
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(entry.name.substringAfterLast('.', "").lowercase())
                ?: "*/*"
            return Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}

internal fun historyButton(body: LinearLayout, name: String, checked: Boolean = false, click: () -> Unit) {
        body.addView(androidx.appcompat.widget.AppCompatButton(body.context,null,
            android.R.attr.borderlessButtonStyle).apply {
            text = if (checked) "✓  $name" else name
            isAllCaps = false
            gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            setTextColor(context.getColor(if (checked) R.color.settings_accent else R.color.settings_text))
            setOnClickListener { click() }
        }, -1, -2)
    }
