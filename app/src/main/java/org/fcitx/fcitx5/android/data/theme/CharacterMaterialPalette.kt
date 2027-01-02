// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

/** Nan Kanhai. The day and night variants retain their stable saved theme ids. */
internal object CharacterMaterialPalette {
    private fun argb(rgb: Long): Int = (0xFF000000L or rgb).toInt()

    private fun themedPalette(name: String, dark: Boolean): Theme {
        val family = name.substringBefore('·')
        return when (family) {
            "南看海" -> if (dark) Theme.Monet(
                isDark = true,
                surfaceContainer = argb(0x13213C),
                surfaceContainerHigh = argb(0x1C3954),
                surfaceBright = argb(0x304966),
                onSurface = argb(0xEBF7FF),
                primary = argb(0x8DE7DA),
                onPrimary = argb(0x132740),
                secondaryContainer = argb(0x253652),
                onSurfaceVariant = argb(0xB6D6EB)
            ) else Theme.Monet(
                isDark = false,
                surfaceContainer = argb(0xB5DAF4),
                surfaceContainerHigh = argb(0xD4EEFF),
                surfaceBright = argb(0xF5FAFF),
                onSurface = argb(0x173956),
                primary = argb(0x325C92),
                onPrimary = argb(0xFFFFFF),
                secondaryContainer = argb(0xD6EBFC),
                onSurfaceVariant = argb(0x274B6E)
            )
            else -> if (dark) ThemeMonet.getDark() else ThemeMonet.getLight()
        }
    }

    fun create(name: String, dark: Boolean): Theme.Builtin {
        val palette = themedPalette(name, dark)
        return Theme.Builtin(
            name = name, isDark = dark,
            backgroundColor = palette.backgroundColor, barColor = palette.barColor,
            keyboardColor = palette.keyboardColor,
            keyBackgroundColor = palette.keyBackgroundColor,
            keyTextColor = palette.keyTextColor, candidateTextColor = palette.candidateTextColor,
            candidateLabelColor = palette.candidateLabelColor, candidateCommentColor = palette.candidateCommentColor,
            altKeyBackgroundColor = palette.altKeyBackgroundColor,
            altKeyTextColor = palette.altKeyTextColor,
            accentKeyBackgroundColor = palette.accentKeyBackgroundColor, accentKeyTextColor = palette.accentKeyTextColor,
            keyPressHighlightColor = palette.keyPressHighlightColor, keyShadowColor = palette.keyShadowColor,
            popupBackgroundColor = palette.popupBackgroundColor, popupTextColor = palette.popupTextColor,
            spaceBarColor = palette.spaceBarColor,
            dividerColor = palette.dividerColor,
            clipboardEntryColor = palette.clipboardEntryColor,
            genericActiveBackgroundColor = palette.genericActiveBackgroundColor,
            genericActiveForegroundColor = palette.genericActiveForegroundColor
        )
    }
}
