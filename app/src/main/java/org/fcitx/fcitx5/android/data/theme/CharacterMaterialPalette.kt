// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

/**
 * Distinct accessible Material color roles for each character.
 *
 * The old implementation ignored "name" and applied the exact same dynamic Monet colors
 * to Liu Kanshan and Nan Kanhai, making their keyboard appearances indistinguishable.
 * These palettes preserve the same role hierarchy and follow the existing light/dark switch.
 * The original theme still follows the system's Monet palette.
 */
internal object CharacterMaterialPalette {
    private fun argb(rgb: Long): Int = (0xFF000000L or rgb).toInt()

    private fun themedPalette(name: String, dark: Boolean): Theme {
        val family = name.substringBefore('·')
        return when (family) {
            "南看海" -> if (dark) Theme.Monet(
                isDark = true,
                surfaceContainer = argb(0x172A33),
                surfaceContainerHigh = argb(0x213943),
                surfaceBright = argb(0x2E4853),
                onSurface = argb(0xE2F3F6),
                primary = argb(0x91D3E9),
                onPrimary = argb(0x073442),
                secondaryContainer = argb(0x2B5660),
                onSurfaceVariant = argb(0xB4D2D8)
            ) else Theme.Monet(
                isDark = false,
                surfaceContainer = argb(0xE5F3F7),
                surfaceContainerHigh = argb(0xCDE6EE),
                surfaceBright = argb(0xFBFEFF),
                onSurface = argb(0x163544),
                primary = argb(0x176E8C),
                onPrimary = argb(0xFFFFFF),
                secondaryContainer = argb(0xC0E9ED),
                onSurfaceVariant = argb(0x385968)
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
            // Keycap depth matched to the photo presets (55 %); the palette's own RGB is kept so
            // the light/dark character variants stay legible.
            keyBackgroundColor = palette.keyBackgroundColor.asTranslucentKeycap(),
            keyTextColor = palette.keyTextColor, candidateTextColor = palette.candidateTextColor,
            candidateLabelColor = palette.candidateLabelColor, candidateCommentColor = palette.candidateCommentColor,
            altKeyBackgroundColor = palette.altKeyBackgroundColor.asTranslucentKeycap(),
            altKeyTextColor = palette.altKeyTextColor,
            accentKeyBackgroundColor = palette.accentKeyBackgroundColor, accentKeyTextColor = palette.accentKeyTextColor,
            keyPressHighlightColor = palette.keyPressHighlightColor, keyShadowColor = palette.keyShadowColor,
            popupBackgroundColor = palette.popupBackgroundColor, popupTextColor = palette.popupTextColor,
            spaceBarColor = palette.spaceBarColor.asTranslucentKeycap(),
            dividerColor = palette.dividerColor,
            clipboardEntryColor = palette.clipboardEntryColor,
            genericActiveBackgroundColor = palette.genericActiveBackgroundColor,
            genericActiveForegroundColor = palette.genericActiveForegroundColor
        )
    }
}
