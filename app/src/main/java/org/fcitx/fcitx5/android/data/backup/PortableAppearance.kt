// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily
import org.fcitx.fcitx5.android.data.theme.KeycapStyle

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
    val fontColor: Int = 0,
) {
    fun checked(): PortableAppearance {
        require(fontColor in -16777216..0)
        require(scale in 85..115 && (selected == null || selected in fonts))
        require(family != KeyboardFontFamily.Imported || selected != null)
        for ((id, label) in fonts) {
            require(id.matches(FONT) && label.length in 1..160 && label.none(Char::isISOControl))
        }
        for ((key, value) in styles) {
            val name = key.substringAfter(':', "")
            require(validThemeName(name))
            if (obsoleteThemeField(key)) continue
            require(value in range(key, name)) { "主题参数超出范围" }
            if (key.startsWith("primaryColorIndex:")) {
                require("tintColor$value:$name" in styles) { "主题缺少所选主体色" }
            }
            if (key.startsWith("tint")) {
                // Reject partial swatches and gaps so a saved colour index keeps its meaning.
                val index = key.substringBefore(':').last().digitToInt()
                require("tintColor$index:$name" in styles && "tintShade$index:$name" in styles &&
                    "tintRich$index:$name" in styles && (index == 0 || "tintColor${index - 1}:$name" in styles)
                ) { "主题调色参数不完整" }
            }
        }
        return if (styles.keys.none(::retired)) this else copy(styles = styles.filterKeys { !retired(it) })
    }

    fun files() = buildSet {
        if (background) add(BACKGROUND)
        fonts.keys.forEach { add("$it.font") }
    }

    companion object {
        private fun validThemeName(name: String) = name.isNotBlank() && name.length <= 128 &&
            name.none { it.isISOControl() || it == '/' || it == '\\' }

        private fun retired(key: String) = key.startsWith("glassBlur:") || key.startsWith("sceneryPhoto:") ||
            obsoleteThemeField(key)

        private fun obsoleteThemeField(key: String) = key.startsWith("gradientMotion:") ||
            key.substringAfter(':', "") in removedPresets

        private val removedPresets = setOf("Sanxia", "Nantaihang", "Hutiaoxia", "Pantheon", "Jinhua", "Paris",
            "Qiantang", "Guilin", "Erhai") + listOf("DawnMist", "Aurora", "Lagoon", "Peach", "Saffron",
            "Grove", "Glacier", "Rose", "Graphite").flatMap { listOf(it + "Light", it + "Dark") }

        // Match KeycapStyle.load on older preference values. Only normalize
        // local exports. Imported archives must still pass checked() as-is.
        fun exportStyles(raw: Map<String, *>): Map<String, Int> = raw.filterKeys { !retired(it) }.mapValues { (key, value) ->
            val limit = range(key, key.substringAfter(':', ""))
            require(value is Int) { "主题参数类型异常" }
            if (limit == 0..1) (if (value == 1) 1 else 0) else value.coerceIn(limit)
        }

        private fun range(key: String, name: String): IntRange = when (key.substringBefore(':')) {
                "blur", "roundness", "photoBlur", "glassBlur" -> 0..100
                "opacity" -> 0..100
                "brightness" -> KeycapStyle.MIN_BRIGHTNESS..KeycapStyle.MAX_BRIGHTNESS
                "primaryColorIndex" -> 0..3
                "profile" -> 1..3
                "capOptions" -> 1..63
                "tone", "tintShade0", "tintShade1", "tintShade2", "tintShade3",
                "tintRich0", "tintRich1", "tintRich2", "tintRich3" -> -100..100
                "tintColor0", "tintColor1", "tintColor2", "tintColor3" -> -16777216..-1
                "sceneryPhoto", "photoMotion", "glass" -> 0..1
                "waterMotion" -> {
                    require(name in setOf("Putuo", "Seine", "Thames"))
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

        const val BACKGROUND = "candidate-bar-background.png"
        private val FONT = Regex("[0-9a-f]{64}")
        private val retiredFields = setOf("toolbarBlur", "toolbarBlurByTheme", "toolbarBlurDefault")

        fun decode(bytes: ByteArray, assets: Set<String>): PortableAppearance {
            val fields = Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
            // Drop only known legacy fields. Other unknown keys must still fail validation.
            return Json.decodeFromJsonElement<PortableAppearance>(JsonObject(fields - retiredFields))
                .checked().also { require(it.files() == assets) }
        }
    }
}

/** Only the OS-provided app root may be an alias. Never follow links below it. */
internal class BackupAppearanceFiles(filesDir: File) {
    private val root = filesDir.canonicalFile

    fun background(): File? {
        val image = File(root, PortableAppearance.BACKGROUND)
        require(image.canonicalFile == image && (!image.exists() || image.isFile)) {
            "候选栏背景路径异常，请重新选择背景图片或恢复默认"
        }
        return image.takeIf { it.isFile }
    }

    fun font(id: String): File {
        val file = if (id == "appearance-font") File(root, id) else {
            require(id.matches(Regex("[0-9a-f]{64}"))) { "导入字体标识异常" }
            val parent = File(root, "appearance-fonts")
            require(parent.canonicalFile == parent) { "导入字体目录异常" }
            File(parent, id)
        }
        require(file.canonicalFile == file && file.isFile) { "导入字体路径异常，请重新导入字体" }
        return file
    }
}
