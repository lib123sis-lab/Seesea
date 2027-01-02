// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.data.theme.ImportedBand
import org.fcitx.fcitx5.android.data.theme.ImportedGeometry
import org.fcitx.fcitx5.android.data.theme.ImportedKey
import org.fcitx.fcitx5.android.input.bar.ui.idle.NumberRow
import org.fcitx.fcitx5.android.input.picker.PickerWindow

/** Keep the actual native definitions. Gestures, binding IDs and split-space handling depend on their types. */
internal class ImportedRows private constructor(
    val definitions: List<List<KeyDef>>,
    val geometry: List<List<Slot>>,
    val heights: List<RowHeight>
) {
    class RowHeight(val weight: Int, val top: Float = 0f, val bottom: Float = 0f)

    // Neighbouring keys share the gap for touch, while the visible caps stay at their source coordinates.
    class Slot(val key: ImportedKey, val start: Int, val end: Int) {
        val width = end - start
        val left = (key.x - start).toFloat() / width
        val right = (end - key.x - key.width).toFloat() / width
    }

    fun position(rows: List<ConstraintLayout>) {
        geometry.forEachIndexed { r, slots ->
            val band = heights.getOrNull(r)
            if (band != null) rows[r].updateLayoutParams<ConstraintLayout.LayoutParams> {
                verticalWeight = band.weight.toFloat()
            }
            slots.forEachIndexed { c, slot ->
                val view = rows[r].getChildAt(c) as KeyView
                view.layoutMarginLeft = slot.left
                view.layoutMarginRight = slot.right
                if (band != null) {
                    view.layoutMarginTop = band.top
                    view.layoutMarginBottom = band.bottom
                }
                view.updateLayoutParams<ConstraintLayout.LayoutParams> {
                    // Space fills its exact remainder, including a hidden language key, even in split mode.
                    matchConstraintPercentWidth = if (slot.key.code == "space") 0f else slot.width / 1000f
                }
            }
        }
    }

    companion object {
        private val controls = listOf("shift", "symbols", "globe", "space", "backspace", "enter")
        private const val digits = "1234567890"
        private val native by lazy {
            val alphabet = TextKeyboard.Layout.flatten().filterIsInstance<AlphabetKey>()
            alphabet.associateBy { it.character.lowercase() } +
                mapOf("shift" to CapsKey(), "backspace" to BackspaceKey(),
                    "punctuation" to LayoutSwitchKey("!?#", PickerWindow.Key.Symbol.name)) +
                listOf("symbols", "comma", "globe", "space", "period", "enter").zip(standardBottomRow())
        }

        private fun definition(key: ImportedKey): KeyDef? {
            native[key.code]?.let { return it }
            val char = key.code.singleOrNull() ?: return null
            if (char in digits) return NumberRow.Layout.single()[digits.indexOf(char)]
            if (char.isLetterOrDigit() || char.isWhitespace() || char.isISOControl() || char.isSurrogate()) return null
            return SymbolKey(key.code, key.width / 1000f)
        }

        // Assign gaps to adjacent touch targets. Keep native equal rows for ambiguous or tiny bands.
        private fun heights(bands: List<ImportedBand>, count: Int): MutableList<RowHeight> {
            if (bands.size != count) return mutableListOf()
            val result = mutableListOf<RowHeight>()
            var start = 0
            for ((i, band) in bands.withIndex()) {
                val next = bands.getOrNull(i + 1)?.top
                if (band.top !in start..999 || band.bottom !in band.top + 1..1000 ||
                    (next != null && next !in band.bottom..999)) return mutableListOf()
                val end = if (next == null) 1000 else (band.bottom + next) / 2
                val weight = end - start
                if (weight * count < 500 || (band.bottom - band.top) * 2 < weight) return mutableListOf()
                result += RowHeight(weight, (band.top - start).toFloat() / weight,
                    (end - band.bottom).toFloat() / weight)
                start = end
            }
            return result
        }

        internal fun nineSlots(grid: ImportedGeometry): List<List<Slot>>? {
            val roles = listOf("词","abc","def","ghi","jkl","mno","pqrs","tuv","wxyz")
            if (grid.nine.size != 3 || grid.nine.any { it.size != 3 } ||
                grid.nine.flatten().map { it.code } != roles) return null
            return grid.nine.map { row ->
                var start = 0
                row.mapIndexed { i, key ->
                    val next = row.getOrNull(i + 1)?.x ?: 1000
                    if (key.x < start || key.width !in 170..500 || key.x + key.width > next) return null
                    val end = if (i == 2) 1000 else (key.x + key.width + next) / 2
                    if (end - start > key.width * 2) return null
                    Slot(key, start, end).also { start = end }
                }
            }
        }

        fun positionNine(grid: ImportedGeometry, rows: List<ConstraintLayout>, fraction: Float) {
            val slots = nineSlots(grid) ?: return
            if (rows.size != 4 || rows.take(3).any { it.childCount != 4 }) return
            val bands = heights(grid.nineBands, 3)
            if (bands.isNotEmpty()) rows.last().updateLayoutParams<ConstraintLayout.LayoutParams> {
                verticalWeight = 1000f / 3
            }
            slots.forEachIndexed { r, row ->
                val band = bands.getOrNull(r)
                if (band != null) rows[r].updateLayoutParams<ConstraintLayout.LayoutParams> {
                    verticalWeight = band.weight.toFloat()
                }
                row.forEachIndexed { c, slot ->
                    val key = rows[r].getChildAt(c) as KeyView
                    key.layoutMarginLeft = slot.left
                    key.layoutMarginRight = slot.right
                    if (band != null) {
                        key.layoutMarginTop = band.top
                        key.layoutMarginBottom = band.bottom
                    }
                    key.updateLayoutParams<ConstraintLayout.LayoutParams> {
                        matchConstraintPercentWidth = fraction * slot.width / 1000f
                    }
                }
            }
        }

        fun create(source: List<List<ImportedKey>>, showNumbers: Boolean,
                   bands: List<ImportedBand> = emptyList()): ImportedRows? {
            if (source.isEmpty()) return null
            val seen = mutableSetOf<String>()
            val rows = source.map { row ->
                var previousEnd = 0
                val sorted = row.sortedBy { it.x }.map { key ->
                    val code = when (key.code) {
                        "," -> "comma"
                        "." -> "period"
                        else -> key.code
                    }
                    // Independent rounding from source pixels can overlap adjacent keys by one unit.
                    val overlap = (previousEnd - key.x).coerceAtLeast(0)
                    if (overlap > 1 || key.width < 30 || !seen.add(code)) return null
                    previousEnd = key.x + key.width
                    key.copy(code = code, x = key.x + overlap, width = key.width - overlap)
                }
                if (sorted.isEmpty()) return null
                sorted
            }.toMutableList()
            if (('a'..'z').any { it.toString() !in seen }) return null
            addMissingControls(rows, seen)
            val heights = heights(bands, source.size)
            val extra = RowHeight(1000 / source.size)
            if (heights.isNotEmpty() && rows.size > source.size) heights.add(extra)
            if (showNumbers && digits.any { it.toString() !in seen }) {
                if (heights.isNotEmpty()) heights.add(0, extra)
                rows.add(0, digits.mapIndexed { i, digit -> ImportedKey(digit.toString(), i * 100, 100) })
            }
            if (rows.size > 7) return null
            val definitions = rows.map { row -> row.map { definition(it) ?: return null } }
            val geometry = rows.map { row ->
                var start = 0
                row.mapIndexed { i, key ->
                    val end = row.getOrNull(i + 1)?.let { (it.x + key.x + key.width) / 2 } ?: 1000
                    Slot(key, start, end).also { start = end }
                }
            }
            return ImportedRows(definitions, geometry, heights)
        }

        private fun addMissingControls(rows: MutableList<List<ImportedKey>>, seen: Set<String>) {
            val missing = controls.filterNot(seen::contains)
            if (missing.isEmpty()) return
            if ("space" in missing) {
                val bottom = listOf("shift", "symbols", "comma", "globe", "space", "period", "backspace", "enter")
                    .filterNot(seen::contains)
                var x = 0
                rows.add(bottom.map { code ->
                    val width = if (code == "space") 1000 - (bottom.size - 1) * 100 else 100
                    ImportedKey(code, x, width).also { x += width }
                })
                return
            }
            // Some skins use unsupported application commands next to space. Reuse their gaps first.
            val index = rows.indexOfFirst { row -> row.any { it.code == "space" } }
            val row = rows[index].toMutableList()
            for (code in missing) {
                val slot = (0..row.size).maxBy { i ->
                    val previous = row.getOrNull(i - 1)
                    (row.getOrNull(i)?.x ?: 1000) - (previous?.let { it.x + it.width } ?: 0)
                }
                val start = row.getOrNull(slot - 1)?.let { it.x + it.width } ?: 0
                val gap = (row.getOrNull(slot)?.x ?: 1000) - start
                if (gap >= 80) {
                    row.add(slot, ImportedKey(code, start, minOf(gap, 120)))
                } else {
                    val space = row.indexOfFirst { it.code == "space" }
                    val key = row[space]
                    if (key.width >= 210) {
                        row[space] = key.copy(x = key.x + 90, width = key.width - 90)
                        row.add(space, ImportedKey(code, key.x, 90))
                    } else {
                        row.replaceAll { it.copy(x = 90 + it.x * 91 / 100, width = it.width * 91 / 100) }
                        row.add(0, ImportedKey(code, 0, 90))
                    }
                }
            }
            rows[index] = row
        }
    }
}
