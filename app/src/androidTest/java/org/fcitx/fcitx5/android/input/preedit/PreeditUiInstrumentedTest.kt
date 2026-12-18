// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.preedit

import android.view.ViewGroup
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PreeditUiInstrumentedTest {
    @Test
    fun normalizedPreviewYieldsToNextPanelOnInsertAndDelete() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val ui = PreeditUi(instrumentation.targetContext, ThemePreset.MaterialLight)
            val row = (ui.root as ViewGroup).getChildAt(0) as TextView

            ui.update(panel("d"))
            assertEquals("d", row.text.toString())
            ui.updateLocal("dt")
            assertEquals("dt", row.text.toString())
            ui.update(panel("d"))
            assertEquals("d", row.text.toString())

            ui.updateLocal("nih")
            ui.update(panel("nihao"))
            assertEquals("nihao", row.text.toString())
            ui.updateLocal("")
            assertEquals("", row.text.toString())
            assertFalse(ui.visible)
        }
    }

    private fun panel(text: String): FcitxEvent.InputPanelEvent.Data =
        FcitxEvent.InputPanelEvent.Data(
            FormattedText(arrayOf(text), intArrayOf(0), text.length),
            FormattedText.Empty,
            FormattedText.Empty,
        )
}
