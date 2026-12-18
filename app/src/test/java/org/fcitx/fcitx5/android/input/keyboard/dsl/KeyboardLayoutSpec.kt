/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard.dsl

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/**
 * Data model for the keyboard layout contracts in `tools/contracts/layouts/`.
 *
 * The JSON files are the reviewable source of truth; [LayoutSpecConsistencyTest] proves that the
 * shipped `TextKeyboard.Layout` still matches them. Keeping the
 * model here (test sources) means the production keyboard does not depend on a parser at runtime.
 */
@Serializable
data class KeyboardLayoutSpec(
    val name: String,
    val rows: List<LayoutRow>
) {
    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        fun decode(text: String): KeyboardLayoutSpec = json.decodeFromString(text)

        fun decodeFile(file: java.io.File): KeyboardLayoutSpec = decode(file.readText())
    }
}

@Serializable
data class LayoutRow(
    val keys: List<KeySpec>
)

/**
 * One key in a layout contract.
 *
 * [press] and the other action fields use a compact, checked encoding:
 * `FcitxKeyAction:Q`, `SymAction:BackSpace`, `CapsAction:false`,
 * `LayoutSwitchAction:?123`, `LangSwitchAction`, `ClearAllTextAction`, ...
 */
@Serializable
data class KeySpec(
    val label: String? = null,
    val alt: String? = null,
    val width: Float = 0.1f,
    val variant: String = "Normal",
    val press: String,
    val longPress: String? = null,
    val repeat: String? = null,
    val swipe: String? = null,
    val doubleTap: String? = null,
    val popupKeyboard: String? = null,
    val popupPreview: String? = null,
    val popupAltPreview: String? = null,
    val popupMenu: List<String>? = null,
    val imageViewId: String? = null
)
