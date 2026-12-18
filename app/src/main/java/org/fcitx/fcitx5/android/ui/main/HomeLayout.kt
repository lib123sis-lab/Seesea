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
        else -> Crop(.5f, .5f)
    }

    fun showSummary(key: String): Boolean = key == "home_nearby"

    fun sample(width: Int, height: Int, target: Int): Int {
        var step = 1
        while (maxOf(width, height) / step > target.coerceAtLeast(1) * 2) step *= 2
        return step
    }
}
