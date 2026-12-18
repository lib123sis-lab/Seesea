// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

/** Resolve from the saved original every time, never from a previously tinted copy. */
internal object ThemeAppearance {
    fun resolve(source: Theme, dark: Boolean, builtins: List<Theme>, monet: List<Theme>): Theme {
        if (source.isDark == dark) return source
        if (source is Theme.Monet) return monet.firstOrNull { it.isDark == dark } ?: source
        if (source is Theme.Builtin) {
            val suffix = if (source.isDark) "Dark" else "Light"
            if (source.name.endsWith(suffix)) {
                val target = source.name.removeSuffix(suffix) + if (dark) "Dark" else "Light"
                builtins.firstOrNull { it.name == target && it.isDark == dark }?.let { return it }
            }
        }

        // Single-palette themes retain artwork, alpha, accent pairs and key identity.
        val ink = if (dark) 0xfffafafa.toInt() else 0xff181818.toInt()
        val secondary = if (dark) 0xffdedede.toInt() else 0xff383838.toInt()
        fun surface(color: Int): Int {
            val target = if (dark) 16 else 250
            fun channel(shift: Int) = (((color ushr shift and 255) * 3 + target * 7) / 10) shl shift
            return (color and -0x1000000) or channel(16) or channel(8) or channel(0)
        }
        return when (source) {
            is Theme.Builtin -> source.copy(
                backgroundColor = surface(source.backgroundColor),
                barColor = surface(source.barColor),
                keyboardColor = surface(source.keyboardColor),
                keyBackgroundColor = surface(source.keyBackgroundColor),
                altKeyBackgroundColor = surface(source.altKeyBackgroundColor),
                popupBackgroundColor = surface(source.popupBackgroundColor),
                spaceBarColor = surface(source.spaceBarColor),
                clipboardEntryColor = surface(source.clipboardEntryColor),
                isDark = dark,
                keyTextColor = ink,
                altKeyTextColor = ink,
                candidateTextColor = ink,
                candidateLabelColor = secondary,
                candidateCommentColor = secondary,
                dividerColor = (ink and 0xffffff) or 0x30000000,
                popupTextColor = ink,
                gradientColors = source.gradientColors?.map(::surface)
            )
            is Theme.Custom -> source.copy(
                backgroundColor = surface(source.backgroundColor),
                barColor = surface(source.barColor),
                keyboardColor = surface(source.keyboardColor),
                keyBackgroundColor = surface(source.keyBackgroundColor),
                altKeyBackgroundColor = surface(source.altKeyBackgroundColor),
                popupBackgroundColor = surface(source.popupBackgroundColor),
                spaceBarColor = surface(source.spaceBarColor),
                clipboardEntryColor = surface(source.clipboardEntryColor),
                isDark = dark,
                keyTextColor = ink,
                altKeyTextColor = ink,
                candidateTextColor = ink,
                candidateLabelColor = secondary,
                candidateCommentColor = secondary,
                dividerColor = (ink and 0xffffff) or 0x30000000,
                popupTextColor = ink,
            )
            else -> source
        }
    }
}
