/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard.db

import android.content.ClipData
import android.content.ClipDescription
import android.os.Build
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import org.fcitx.fcitx5.android.utils.timestamp
import org.fcitx.fcitx5.android.data.clipboard.sync.VerificationCode

@Entity(tableName = ClipboardEntry.TABLE_NAME)
data class ClipboardEntry(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val text: String,
    val pinned: Boolean = false,
    @ColumnInfo(defaultValue = "-1")
    val timestamp: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = ClipDescription.MIMETYPE_TEXT_PLAIN)
    val type: String = ClipDescription.MIMETYPE_TEXT_PLAIN,
    @ColumnInfo(defaultValue = "0")
    val deleted: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val sensitive: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val pinRank: Int = 0
) {
    companion object {
        const val TABLE_NAME = "clipboard"

        private val IS_SENSITIVE = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ClipDescription.EXTRA_IS_SENSITIVE
        } else {
            "android.content.extra.IS_SENSITIVE"
        }

        fun fromClipData(
            clipData: ClipData,
            transformer: ((String) -> String)? = null
        ): ClipboardEntry? {
            val desc = clipData.description
            // Keep one copy operation as one history item, in the original order.
            // Never coerce a URI to text or fetch provider data here.
            val parts = (0 until clipData.itemCount).mapNotNull { index ->
                clipData.getItemAt(index)?.text?.toString()?.takeIf { it.isNotEmpty() }
            }
            if (parts.isEmpty()) return null
            val str = parts.joinToString("\n")
            val sensitive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                desc.extras?.getBoolean(IS_SENSITIVE) ?: false
            } else {
                false
            }
            return ClipboardEntry(
                text = if (transformer != null) transformer(str) else str,
                timestamp = clipData.timestamp().takeIf { it > 0L } ?: System.currentTimeMillis(),
                type = if (clipData.itemCount == 1 && desc.mimeTypeCount > 0) desc.getMimeType(0) else ClipDescription.MIMETYPE_TEXT_PLAIN,
                sensitive = sensitive || parts.any { VerificationCode.extractForLocalFill(it) != null }
            )
        }
    }
}