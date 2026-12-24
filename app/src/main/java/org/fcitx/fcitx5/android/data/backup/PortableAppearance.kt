// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import java.io.File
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
    val fontColor: Int = 0,
) {
    fun checked(): PortableAppearance {
        require(fontColor in -16777216..0)
        require(toolbarBlur in 0..100)
        require(scale in 85..115 && (selected == null || selected in fonts))
        require(family != KeyboardFontFamily.Imported || selected != null)
        for ((id, label) in fonts) {
            require(id.matches(FONT) && label.length in 1..160 && label.none(Char::isISOControl))
        }
        for ((key, value) in styles) {
            val name = key.substringAfter(':', "")
            require(name.isNotBlank() && name.length <= 128 && name.none(Char::isISOControl))
            require(value in range(key, name)) { "主题参数超出范围" }
        }
        return this
    }

    fun files() = buildSet {
        if (background) add(BACKGROUND)
        fonts.keys.forEach { add("$it.font") }
    }

    companion object {
        // Match KeycapStyle.load on older preference values. Only normalize
        // local exports. Imported archives must still pass checked() as-is.
        fun exportStyles(raw: Map<String, *>): Map<String, Int> = raw.mapValues { (key, value) ->
            val limit = range(key, key.substringAfter(':', ""))
            require(value is Int) { "主题参数类型异常" }
            if (limit == 0..1) (if (value == 1) 1 else 0) else value.coerceIn(limit)
        }

        private fun range(key: String, name: String): IntRange = when (key.substringBefore(':')) {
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

        const val BACKGROUND = "candidate-bar-background.png"
        private val FONT = Regex("[0-9a-f]{64}")
        fun decode(bytes: ByteArray, assets: Set<String>) =
            Json.decodeFromString<PortableAppearance>(bytes.decodeToString(throwOnInvalidSequence = true))
                .checked().also { require(it.files() == assets) }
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
