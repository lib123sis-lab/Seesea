/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard.dsl

/**
 * Small builder that makes a layout contract expressible in Kotlin, so new keyboards can be
 * prototyped in tests without hand-writing JSON. The shipped implementations stay unchanged; the
 * consistency test rebuilds one contract through this DSL and compares it field by field.
 */
class LayoutSpecBuilder internal constructor(private val name: String) {
    private val rows = mutableListOf<LayoutRow>()

    fun row(vararg keys: KeySpec) {
        require(keys.isNotEmpty()) { "a layout row cannot be empty" }
        rows += LayoutRow(keys.toList())
    }

    fun build(): KeyboardLayoutSpec {
        require(rows.isNotEmpty()) { "a layout needs at least one row" }
        return KeyboardLayoutSpec(name, rows.toList())
    }
}

fun layoutSpec(name: String, block: LayoutSpecBuilder.() -> Unit): KeyboardLayoutSpec =
    LayoutSpecBuilder(name).apply(block).build()

fun textKey(
    label: String,
    press: String,
    width: Float = 0.1f,
    variant: String = "Normal",
    alt: String? = null,
    longPress: String? = null,
    repeat: String? = null,
    swipe: String? = null,
    doubleTap: String? = null,
    popupKeyboard: String? = null,
    popupPreview: String? = null,
    popupAltPreview: String? = null,
    popupMenu: List<String>? = null,
    imageViewId: String? = null
): KeySpec = KeySpec(
    label = label,
    alt = alt,
    width = width,
    variant = variant,
    press = press,
    longPress = longPress,
    repeat = repeat,
    swipe = swipe,
    doubleTap = doubleTap,
    popupKeyboard = popupKeyboard,
    popupPreview = popupPreview,
    popupAltPreview = popupAltPreview,
    popupMenu = popupMenu,
    imageViewId = imageViewId
)

fun imageKey(
    press: String,
    width: Float = 0.1f,
    variant: String = "Normal",
    longPress: String? = null,
    repeat: String? = null,
    doubleTap: String? = null,
    imageViewId: String
): KeySpec = KeySpec(
    label = null,
    width = width,
    variant = variant,
    press = press,
    longPress = longPress,
    repeat = repeat,
    doubleTap = doubleTap,
    imageViewId = imageViewId
)

private const val ONE_THIRD = 0.33333334f
