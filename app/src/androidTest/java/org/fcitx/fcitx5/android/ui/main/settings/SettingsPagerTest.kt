// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class SettingsPagerTest {
    @Test fun pagesKeepOriginalItemAndClampAfterDeletion() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val list = SettingsPagedList(instrumentation.targetContext)
            val body = list.getChildAt(0) as LinearLayout
            val footer = list.footer
            var selected = ""
            list.show((1..11).toList(), 0, { it.toString() }) { item, page -> selected = "$item@$page" }
            assertEquals(9, body.childCount)
            assertFalse(footer.getChildAt(0).isEnabled)
            repeat(2) { footer.getChildAt(2).performClick() }
            assertEquals("3 / 3", (footer.getChildAt(1) as TextView).text.toString())
            assertFalse(footer.getChildAt(2).isEnabled)
            body.getChildAt(0).performClick()
            assertEquals("11@2", selected)
            footer.getChildAt(0).performClick()
            assertEquals("6", (body.getChildAt(0) as TextView).text.toString())
            list.show(listOf("left"), 1, { it }) { _, _ -> }
            assertEquals(View.GONE, footer.visibility)
            assertEquals("left", (body.getChildAt(0) as TextView).text.toString())
        }
    }
}
