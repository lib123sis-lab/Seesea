// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.view.ContextThemeWrapper
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.R as MaterialR
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DictionaryResourceActionsInstrumentedTest {
    @Test fun statusAndIndividualControlsShareVisibleDialogContent() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext,
                MaterialR.style.Theme_Material3_DayNight_NoActionBar)
            val content = DictionaryBulkDialog.resourceActionsContent(
                context,
                "已安装并启用\n下载包大小 3 MB",
                listOf("重新下载并检查此版本", "停用", "卸载此词库", "查看或导入词库"))

            assertEquals(5, content.childCount)
            assertTrue((content.getChildAt(0) as TextView).text.contains("已安装并启用"))
            val labels = (1 until content.childCount).map { (content.getChildAt(it) as MaterialButton).text.toString() }
            assertEquals(listOf("重新下载并检查此版本", "停用", "卸载此词库", "查看或导入词库"), labels)
        }
    }
}
