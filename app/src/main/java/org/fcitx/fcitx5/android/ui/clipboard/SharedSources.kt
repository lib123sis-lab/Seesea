// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.clipboard

import android.content.Context
import android.content.Intent
import androidx.core.text.HtmlCompat
import org.fcitx.fcitx5.android.R
import android.provider.OpenableColumns
import org.fcitx.fcitx5.android.data.localsend.LocalSendOutbox

internal data class SharedItem(
    val uri: android.net.Uri?,
    val name: String,
    val size: Long,
    val message: String? = null
)

internal object SharedSources {
    fun collect(context: Context, intent: Intent?): List<SharedItem> = with(context) {
        if (intent == null) return@with emptyList()
        val found = ArrayList<SharedItem>()
        val messages = mutableListOf<String>()
        fun addUri(uri: android.net.Uri) {
            if (uri.scheme != "content") return
            val name = LocalSendOutbox.resolveName(contentResolver, uri, found.size)
            found.add(SharedItem(uri, name, querySize(uri)))
        }

        fun addText(text: CharSequence) {
            if (text.isNotEmpty()) messages.add(text.toString())
        }

        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                val item = clip.getItemAt(i)
                val uri = item.uri
                if (uri != null) {
                    addUri(uri)
                } else {
                    item.text?.let { addText(it) }
                    item.htmlText?.let { html ->
                        if (item.text == null) addText(HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_LEGACY))
                    }
                }
            }
        }
        // Some providers put only a preview in ClipData and the full list in EXTRA_STREAM.
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val inClip = found.mapNotNullTo(HashSet()) { it.uri }
            @Suppress("DEPRECATION")
            val streams = intent.getParcelableArrayListExtra<android.os.Parcelable>(Intent.EXTRA_STREAM)
            streams?.forEach { if (it is android.net.Uri && it !in inClip) addUri(it) }
        } else if (found.isEmpty()) {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)?.let(::addUri)
        }
        if (found.isEmpty() && messages.isEmpty()) intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let(::addText)
        if (messages.isNotEmpty()) {
            val text = messages.joinToString("\n")
            found.add(SharedItem(null, getString(R.string.nearby_text), text.toByteArray().size.toLong(), text))
        }
        found
    }

    private fun Context.querySize(uri: android.net.Uri): Long {
        if (uri.scheme != "content") return -1L
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    val index = it.getColumnIndex(OpenableColumns.SIZE)
                    if (index >= 0 && !it.isNull(index)) it.getLong(index) else -1L
                } else -1L
            } ?: -1L
        } catch (_: Exception) {
            -1L
        }
    }
}
