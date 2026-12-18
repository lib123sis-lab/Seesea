package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceUi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `enableUiOn` greys a row out, `visibleUiOn` removes it entirely. The settings renderer and the
 * search catalog both rely on [ManagedPreferenceUi.isVisible], so keep the two semantics apart.
 */
class ManagedPreferenceVisibilityTest {
    @Test
    fun visibleUiOnDefaultsToVisible() {
        val item = ManagedPreferenceUi.Switch(title = 0, key = "k", defaultValue = false)
        assertTrue(item.isVisible())
        assertTrue(item.isEnabled())
    }

    @Test
    fun hiddenItemStaysHiddenRegardlessOfEnabledState() {
        val item = ManagedPreferenceUi.Switch(
            title = 0, key = "k", defaultValue = true,
            enableUiOn = { true }, visibleUiOn = { false }
        )
        assertFalse(item.isVisible())
        // Hidden and enabled are orthogonal: the underlying preference can still be enabled.
        assertTrue(item.isEnabled())
    }

    @Test
    fun disabledItemRemainsVisible() {
        val item = ManagedPreferenceUi.EditTextInt(
            title = 0, key = "k", defaultValue = 1, min = 0, max = 10,
            enableUiOn = { false }
        )
        assertTrue(item.isVisible())
        assertFalse(item.isEnabled())
    }

    @Test
    fun seekBarPropagatesVeto() {
        val item = ManagedPreferenceUi.SeekBarInt(
            title = 0, key = "k", defaultValue = 5, min = 0, max = 10,
            visibleUiOn = { false }
        )
        assertFalse(item.isVisible())
    }
}
