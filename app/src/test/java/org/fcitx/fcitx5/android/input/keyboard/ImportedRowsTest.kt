// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.data.theme.ImportedKey
import org.fcitx.fcitx5.android.data.theme.ImportedBand
import org.fcitx.fcitx5.android.data.theme.ImportedGeometry
import org.fcitx.fcitx5.android.input.bar.ui.idle.NumberRow
import org.junit.Assert.*
import org.junit.Test

class ImportedRowsTest {
    @Test fun nineGridPreservesSideActionsAndSharesGapsOnlyBetweenCellTargets() {
        val names = listOf("词","abc","def","ghi","jkl","mno","pqrs","tuv","wxyz")
        val grid = ImportedGeometry(nine = names.chunked(3).map { row ->
            listOf(ImportedKey(row[0], 0, 260), ImportedKey(row[1], 300, 380), ImportedKey(row[2], 700, 300))
        })
        val slots = requireNotNull(ImportedRows.nineSlots(grid))
        for (row in slots) {
            assertEquals(listOf(280, 410, 310), row.map { it.width })
            assertEquals(listOf(0, 280, 690), row.map { it.start })
            assertEquals(1000, row.last().end)
            assertEquals(20f / 410, row[1].left, .0001f)
        }
        assertNull(ImportedRows.nineSlots(grid.copy(nine = grid.nine.reversed())))
        assertNull(ImportedRows.nineSlots(grid.copy(nine = grid.nine.map { row ->
            row.toMutableList().apply { this[1] = this[1].copy(x = 200) }
        })))
    }

    private fun row(letters: String, offset: Int = 0) =
        letters.mapIndexed { index, c -> ImportedKey(c.toString(), offset + index * 100, 100) }

    private val letters = listOf(
        row("qwertyuiop"), row("asdfghjkl", 50),
        listOf(ImportedKey("shift", 0, 150)) + row("zxcvbnm", 150) + ImportedKey("backspace", 850, 150)
    )
    private val bottom = listOf(
        ImportedKey("punctuation", 0, 90), ImportedKey("symbols", 90, 140),
        ImportedKey("globe", 230, 90), ImportedKey("space", 320, 430),
        ImportedKey("!", 750, 100), ImportedKey("enter", 850, 150)
    )

    @Test fun skinAddsRealNumberAndPunctuationKeysAndRetainsBindings() {
        val source = listOf(row("1234567890")) + letters + listOf(bottom)
        for (pref in listOf(false, true)) {
            val result = requireNotNull(ImportedRows.create(source, pref))
            assertEquals(source, result.geometry.map { row -> row.map { it.key } })
            val keys = result.definitions
            assertEquals(NumberRow.Layout.single(), keys.first())
            assertTrue(keys[1].all { it is AlphabetKey })
            assertTrue(keys[3].last() is BackspaceKey)
            assertTrue(keys.last()[3] is SpaceKey)
            assertEquals(listOf("symbols", "numbers", "world", "space", "!", "enter"),
                keys.last().map { KeyCustomizer.keyId(it, "pinyin_26") })
            assertEquals("num1", KeyCustomizer.keyId(keys.first().first(), "pinyin_26"))
        }
    }

    @Test fun asymmetricSpacingSurvivesRoundingAndUnsortedRecords() {
        val uneven = row("asdfghjkl", 45).toMutableList()
        uneven[0] = ImportedKey("a", 35, 80)
        uneven[2] = ImportedKey("d", 244, 101)
        val source = listOf(letters.first(), uneven.reversed(), letters.last(), bottom)
        val slots = requireNotNull(ImportedRows.create(source, false)).geometry[1]
        assertEquals(1000, slots.sumOf { it.width })
        assertEquals(130, slots.first().end)
        assertEquals(35f, slots.first().width * slots.first().left, .01f)
        assertEquals(15f, slots.first().width * slots.first().right, .01f)
        assertEquals(245, slots[2].key.x)
        assertEquals(100, slots[2].key.width)
    }

    @Test fun missingControlsAreRestoredOnceAndNumberPreferenceStillApplies() {
        for (source in listOf(letters, letters + listOf(bottom.filter { it.code != "globe" }))) {
            val plan = requireNotNull(ImportedRows.create(source, true))
            assertEquals(5, plan.definitions.size)
            val ids = plan.definitions.flatten().map { KeyCustomizer.keyId(it, "pinyin_26") }
            for (id in listOf("caps", "back", "world", "numbers", "enter", "space", "num9"))
                assertEquals(id, 1, ids.count { it == id })
        }
    }

    @Test fun oldIncompleteDuplicateAndOverlappingLayoutsUseBuiltInFallback() {
        assertNull(ImportedRows.create(emptyList(), false))
        assertNull(ImportedRows.create(letters.drop(1), false))
        assertNull(ImportedRows.create(letters + listOf(row("a")), false))
        assertNull(ImportedRows.create(letters + listOf(bottom + ImportedKey("?", 60, 80)), false))
    }

    @Test fun rowWeightsShareTouchGapsAndKeepVisibleEdges() {
        val bands = listOf(ImportedBand(20, 200), ImportedBand(240, 500),
            ImportedBand(540, 740), ImportedBand(780, 980))
        val source = letters + listOf(bottom)
        val plan = requireNotNull(ImportedRows.create(source, false, bands))
        assertEquals(listOf(220, 300, 240, 240), plan.heights.map { it.weight })
        var start = 0
        plan.heights.forEachIndexed { i, row ->
            assertEquals(bands[i].top.toFloat(), start + row.top * row.weight, .01f)
            start += row.weight
            assertEquals(bands[i].bottom.toFloat(), start - row.bottom * row.weight, .01f)
        }
        val extra = requireNotNull(ImportedRows.create(letters, true,
            listOf(ImportedBand(0, 300), ImportedBand(300, 700), ImportedBand(700, 1000))))
        assertEquals(listOf(333, 300, 400, 300, 333), extra.heights.map { it.weight })
    }

    @Test fun missingOverlappingOrTinyBandsKeepHorizontalLayoutAndEqualHeight() {
        for (bands in listOf(emptyList(), listOf(ImportedBand(0, 500)),
            listOf(ImportedBand(0, 400), ImportedBand(350, 700), ImportedBand(700, 1000)),
            listOf(ImportedBand(0, 50), ImportedBand(50, 700), ImportedBand(700, 1000)))) {
            val plan = requireNotNull(ImportedRows.create(letters, false, bands))
            assertTrue(plan.heights.isEmpty())
            assertEquals(letters.first(), plan.geometry.first().map { it.key })
        }
    }
}
