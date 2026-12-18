// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.view.ContextThemeWrapper
import android.widget.Button
import android.widget.LinearLayout
import androidx.core.view.descendants
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.checkbox.MaterialCheckBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.junit.Assert.*
import org.junit.Test

class NearbyClipboardPickerTest {
    @Test fun manualSharingIncludesFlaggedTextOnlyWhenChecked() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(app, ClipboardDatabase::class.java).build()
        try {
            val dao = db.clipboardDao()
            dao.insert(ClipboardEntry(text = "Pinned", pinned = true, sensitive = true))
            dao.insert(ClipboardEntry(text = "OTP 123456", sensitive = true, timestamp = 5))
            dao.insert(ClipboardEntry(text = "Removed", deleted = true))
            dao.insert(ClipboardEntry(text = "Photo", type = "image/png"))
            dao.insert(ClipboardEntry(text = "Pinned", timestamp = 3))
            dao.insert(ClipboardEntry(text = "Recent", timestamp = 4))
            val data = listOf(true, false).associateWith { dao.sharePage(it, 20, 0) }
            withContext(Dispatchers.Main.immediate) {
                val ctx = ContextThemeWrapper(app, com.google.android.material.R.style.Theme_Material3_DayNight_NoActionBar)
                val send = Button(ctx)
                val body = LinearLayout(ctx)
                val picker = NearbyClipboardPicker(ctx, this, send) { pinned, _ -> data.getValue(pinned) }
                picker.show(body)
                val rows = body.descendants.filterIsInstance<MaterialCheckBox>().toList()
                assertEquals(listOf("Pinned", "OTP 123456", "Recent"), rows.map { it.text.toString() })
                assertFalse(send.isEnabled)
                assertEquals("", picker.message())
                rows[2].performClick()
                rows[0].performClick()
                assertEquals("Recent\nPinned", picker.message())
                rows[1].performClick()
                rows[2].performClick()
                assertEquals("Pinned\nOTP 123456", picker.message())
                body.removeAllViews()
                picker.show(body)
                assertTrue(send.isEnabled)
                picker.close()
                assertEquals("", picker.message())
            }
        } finally {
            db.close()
        }
    }
}
