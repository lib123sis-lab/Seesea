// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import android.text.TextUtils
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.checkbox.MaterialCheckBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.design.DesignTokens

/** Dialog-scoped selection. Never read the system clipboard or persist a draft. */
internal class NearbyClipboardPicker(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val send: Button,
    private val read: suspend (Boolean, Int) -> List<ClipboardEntry> = ClipboardManager::sharePage
) {
    private val checked = linkedSetOf<String>()
    private val seen = hashSetOf<String>()
    private val root = column()
    private val loads = mutableListOf<Job>()
    private var started = false
    private fun column() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private fun dp(value: Int) = (value * ctx.resources.displayMetrics.density).toInt()

    fun show(parent: LinearLayout) {
        parent.addView(root)
        updateSend()
        if (started) return
        started = true
        val pinned = column()
        val recent = column()
        root.addView(pinned)
        root.addView(recent)
        loads += scope.launch {
            page(pinned, true, 0)
            page(recent, false, 0)
            if (seen.isEmpty()) root.addView(TextView(ctx).apply {
                setPadding(dp(8), dp(20), dp(8), dp(20))
                setText(R.string.clipboard_sync_share_empty)
            })
        }
    }

    private suspend fun page(group: LinearLayout, pinned: Boolean, offset: Int) {
        val rows = read(pinned, offset)
        if (rows.isEmpty()) return
        val fresh = rows.filter { it.text.isNotBlank() && seen.add(it.text) }
        if (group.childCount == 0 && fresh.isNotEmpty()) group.addView(TextView(ctx).apply {
            setPadding(dp(8), dp(12), 0, dp(4))
            setText(if (pinned) R.string.nearby_clip_pinned else R.string.nearby_clip_recent)
        })
        for (entry in fresh) {
            val value = entry.text
            group.addView(MaterialCheckBox(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                minHeight = dp(48)
                isSaveEnabled = false
                text = value.take(256)
                textSize = DesignTokens.Type.bodySp
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                setOnLongClickListener {
                    val expand = maxLines == 3
                    maxLines = if (expand) Int.MAX_VALUE else 3
                    text = if (expand) value else value.take(256)
                    true
                }
                setOnCheckedChangeListener { _, selected ->
                    if (selected) checked.add(value) else checked.remove(value)
                    updateSend()
                }
            })
        }
        if (rows.size == 20) group.addView(Button(ctx).apply {
            setText(R.string.nearby_clip_more)
            setOnClickListener {
                group.removeView(this)
                loads += scope.launch { page(group, pinned, offset + rows.size) }
            }
        })
    }

    private fun updateSend() {
        send.text = ctx.getString(R.string.nearby_clip_send, checked.size)
        send.isEnabled = checked.isNotEmpty()
    }

    fun message() = checked.joinToString("\n")
    fun close() {
        loads.forEach { it.cancel() }
        checked.clear()
        seen.clear()
    }
}
