// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

/** Focal placement is normalized to the available cover overflow, not the device size. */
internal object HomeLayout {
    data class Crop(val x: Float, val y: Float, val zoom: Float = 1f)
    fun crop(name: String) = when (name) {
        "Academy" -> Crop(.02f, .84f, 1.25f)
        "Qiantang" -> Crop(.5f, .51f)
        "Everest" -> Crop(.5f, .15f)
        "Putuo" -> Crop(.50f, .49f)
        "Pantheon" -> Crop(.58f, .20f)
        "Communards" -> Crop(.5f, .62f)
        "Sanxia" -> Crop(.5f, .52f)
        "Hutiaoxia" -> Crop(.45f, .72f)
        "Tengwang" -> Crop(.45f, .29f)
        "Nantaihang" -> Crop(.5f, .40f)
        "Nalanda" -> Crop(.55f, .48f)
        "Louvre" -> Crop(.52f, .46f)
        "Erhai" -> Crop(.56f, .57f)
        "Hangzhou" -> Crop(.34f, .56f)
        "Guilin" -> Crop(.47f, .36f)
        "Haizi" -> Crop(.54f, .54f)
        "Jinhua" -> Crop(.6f, .48f)
        "Xinyang" -> Crop(.4f, .52f)
        "Seine" -> Crop(.44f, .58f)
        "Thames" -> Crop(.58f, .57f)
        "Paris" -> Crop(.52f, .33f)
        "Berlin" -> Crop(.53f, .44f)
        "Hesse" -> Crop(.46f, .65f)
        "Journey" -> Crop(.56f, .48f)
        "Halley" -> Crop(.57f, .42f)
        "Aries" -> Crop(.43f, .47f)
        "Taurus" -> Crop(.47f, .54f)
        "Gemini" -> Crop(.53f, .41f)
        "Cancer" -> Crop(.52f, .55f)
        "Leo" -> Crop(.46f, .46f)
        "Virgo" -> Crop(.51f, .45f)
        "Libra" -> Crop(.48f, .56f)
        "Scorpius" -> Crop(.47f, .49f)
        "Sagittarius" -> Crop(.55f, .43f)
        "Capricornus" -> Crop(.51f, .48f)
        "Aquarius" -> Crop(.53f, .51f)
        "Pisces" -> Crop(.49f, .45f)
        else -> Crop(.5f, .5f)
    }

    fun split(widthDp: Int, heightDp: Int) =
        widthDp >= 900 && heightDp >= 540 && widthDp * 10 >= heightDp * 12

    fun panelWidth(widthDp: Int, name: String = ""): Int {
        val percent = when (name.removeSuffix("Light").removeSuffix("Dark")) {
            "Saturn", "Halley", "Seine", "Thames", "Sanxia", "Aurora" -> 42
            "Earth", "Jupiter", "Sun", "Guilin", "Hangzhou", "Lagoon", "DawnMist" -> 40
            "Material", "Graphite", "Pixel", "AMOLEDBlack", "Monokai" -> 34
            "Monet", "Nord", "Peach", "Rose", "Glacier", "Grove", "Saffron" -> 36
            else -> 38
        }
        return (widthDp * percent / 100).coerceIn(310, minOf(540, (widthDp - 520).coerceAtLeast(310)))
    }

    data class Placement(val scale: Float, val left: Float, val top: Float)
    fun artwork(name: String, width: Int, height: Int, bw: Int, bh: Int,
                character: Boolean, planet: Boolean): Placement {
        val focus = crop(name)
        if (character || planet) {
            val span = when (name) {
                "Saturn" -> .99f
                "Sun" -> .94f
                "Jupiter" -> .92f
                "Earth" -> .89f
                "Uranus" -> .87f
                "Neptune" -> .86f
                "Venus" -> .84f
                "Mars" -> .81f
                "Moon" -> .79f
                "Mercury" -> .76f
                "Pluto" -> .74f
                else -> .85f
            }
            val scale = minOf(width * span / bw,
                height * (if (character) .70f else .73f) / bh)
            return Placement(scale, (width - bw * scale) / 2, height * .59f - bh * scale / 2)
        }
        val scale = maxOf(width.toFloat() / bw, height.toFloat() / bh)
        return Placement(scale, (width - bw * scale) * focus.x, (height - bh * scale) * focus.y)
    }

    fun showSummary(key: String): Boolean = key == "home_nearby"

    fun sample(width: Int, height: Int, target: Int): Int {
        var step = 1
        while (maxOf(width, height) / step > target.coerceAtLeast(1) * 2) step *= 2
        return step
    }
}
