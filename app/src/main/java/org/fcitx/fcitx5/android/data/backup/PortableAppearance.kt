// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily

/** File names are derived from content IDs, never from user-supplied display labels. */
@Serializable
internal data class PortableAppearance(
    val family: KeyboardFontFamily,
    val scale: Int,
    val styles: Map<String, Int>,
    val blur: Boolean,
    val background: Boolean,
    val fonts: Map<String, String>,
    val selected: String? = null,
    val toolbarBlur: Int = 60,
) {
    fun checked(): PortableAppearance {
        require(toolbarBlur in 0..100)
        require(scale in 85..115 && (selected == null || selected in fonts))
        require(family != KeyboardFontFamily.Imported || selected != null)
        for ((id, label) in fonts) {
            require(id.matches(FONT) && label.length in 1..160 && label.none(Char::isISOControl))
        }
        for ((key, value) in styles) {
            val name = key.substringAfter(':', "")
            require(name.isNotBlank() && name.length <= 128 && name.none(Char::isISOControl))
            val range = when (key.substringBefore(':')) {
                "blur", "roundness", "photoBlur" -> 0..100
                "opacity" -> 35..100
                "brightness" -> 40..100
                "tone" -> -100..100
                "sceneryPhoto", "photoMotion" -> 0..1
                "waterMotion" -> {
                    require(name in setOf("Sanxia", "Hutiaoxia", "Qiantang", "Putuo", "Guilin", "Erhai", "Seine", "Thames"))
                    0..1
                }
                "celestialMotion" -> {
                    require(name in setOf(
                        "Earth", "Moon", "Sun", "Mercury", "Venus", "Mars", "Jupiter", "Saturn",
                        "Uranus", "Neptune", "Pluto", "Halley", "Aries", "Taurus", "Gemini", "Cancer",
                        "Leo", "Virgo", "Libra", "Scorpius", "Sagittarius", "Capricornus", "Aquarius", "Pisces"
                    ))
                    0..1
                }
                else -> throw IllegalArgumentException("Unknown keycap property")
            }
            require(value in range)
        }
        return this
    }

    fun files() = buildSet {
        if (background) add(BACKGROUND)
        fonts.keys.forEach { add("$it.font") }
    }

    companion object {
        const val BACKGROUND = "candidate-bar-background.png"
        private val FONT = Regex("[0-9a-f]{64}")
        fun decode(bytes: ByteArray, assets: Set<String>) =
            Json.decodeFromString<PortableAppearance>(bytes.decodeToString(throwOnInvalidSequence = true))
                .checked().also { require(it.files() == assets) }
    }
}
