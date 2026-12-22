// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.content.ComponentCallbacks2
import org.fcitx.fcitx5.android.data.theme.AppearanceFonts
import org.fcitx.fcitx5.android.data.theme.ThemeManager

/** Never drop active editor state or model owners under memory pressure. */
internal object InputCachePolicy {
    fun releaseIdle(pressure: Boolean = false) {
        org.fcitx.fcitx5.android.input.candidates.CommonReadings.current.trimQueries()
        org.fcitx.fcitx5.android.data.theme.CharacterExtensionAssets.clear()
        org.fcitx.fcitx5.android.data.theme.MascotArtworkView.trimAtlases()
        org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars.trimQueries()
        AppearanceFonts.trim(ThemeManager.prefs.keyboardFontFamily.getValue())
        org.fcitx.fcitx5.android.input.picker.StickerAssets.clear()
        org.fcitx.fcitx5.android.input.voice.VoiceHomophoneAssets.release()
        org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon.trimMemory(pressure)
        org.fcitx.fcitx5.android.data.theme.ThemeSceneryBackdrop.trim()
        org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeKeyboardThumbnail.trim()
        org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeFeatureArt.trim()
    }

    fun onTrim(level: Int, enforceStorage: () -> Unit) {
        val models = org.fcitx.fcitx5.android.core.runtime.ModelResidency
        if (models.underPressure(level)) models.pressure(android.os.SystemClock.elapsedRealtime())
        else models.editorIdle(org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy.canPrewarm)
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return
        releaseIdle(models.underPressure(level))
        enforceStorage()
    }
}
