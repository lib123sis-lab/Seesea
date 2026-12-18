/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClipboardRichTextFallbackTest {
    @Test
    fun htmlClipPersistsTheSuppliedPlainTextFallback() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val plainText = "合成文本\nsecond line <tag> & emoji 😄"
        val htmlText = "<strong>合成文本</strong><br>second line &lt;tag&gt; &amp; emoji 😄"
        val clip = ClipData.newHtmlText("synthetic rich text", plainText, htmlText)
        val entry = requireNotNull(ClipboardEntry.fromClipData(clip))

        val database = Room.inMemoryDatabaseBuilder(context, ClipboardDatabase::class.java).build()
        try {
            val dao = database.clipboardDao()
            val id = dao.insert(entry).toInt()
            assertEquals(plainText, dao.get(id)?.text)
        } finally {
            database.close()
        }
    }

    @Test
    fun plainTextAndUriOnlyImagesRemainDistinct() {
        val plainText = "synthetic <literal> & text"
        val plainClip = ClipData.newPlainText("synthetic plain text", plainText)
        assertEquals(plainText, ClipboardEntry.fromClipData(plainClip)?.text)

        val imageClip = ClipData(
            ClipDescription("synthetic image", arrayOf("image/png")),
            ClipData.Item(Uri.parse("content://org.fcitx.synthetic/image.png")),
        )
        assertNull(ClipboardEntry.fromClipData(imageClip))
    }
}
