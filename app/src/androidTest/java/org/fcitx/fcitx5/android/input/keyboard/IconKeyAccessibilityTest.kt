package org.fcitx.fcitx5.android.input.keyboard

import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.junit.Assert.*
import org.junit.Test

class IconKeyAccessibilityTest {
    @Test fun imageKeysCarryLocalizedMeaningAndReturnTracksAction() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            fun image(appearance: KeyDef.Appearance) = ImageKeyView(context, ThemeManager.activeTheme, appearance as KeyDef.Appearance.Image)
            val backspace = image(BackspaceKey().appearance)
            val mode = image(LanguageKey().appearance)
            val enter = image(ReturnKey().appearance)
            assertEquals(context.getString(R.string.key_a11y_backspace), backspace.contentDescription)
            assertEquals(context.getString(R.string.key_a11y_switch_mode), mode.contentDescription)
            assertEquals(context.getString(R.string.key_a11y_return), enter.contentDescription)
            enter.setReturnDrawable(R.drawable.ic_baseline_search_24)
            assertEquals(context.getString(R.string.key_a11y_search), enter.contentDescription)
            enter.setReturnDrawable(R.drawable.ic_baseline_send_24)
            assertEquals(context.getString(R.string.key_a11y_send), enter.contentDescription)
            enter.setReturnDrawable(R.drawable.ic_baseline_done_24)
            assertEquals(context.getString(R.string.key_a11y_done), enter.contentDescription)
            enter.setReturnDrawable(R.drawable.ic_baseline_keyboard_return_24)
            assertEquals(context.getString(R.string.key_a11y_return), enter.contentDescription)
        }
    }
}
