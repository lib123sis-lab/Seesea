// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard

import org.fcitx.fcitx5.android.data.clipboard.ClipboardBatch.Item
import org.fcitx.fcitx5.android.data.clipboard.ClipboardBatch.Part.Image
import org.fcitx.fcitx5.android.data.clipboard.ClipboardBatch.Part.Text
import org.fcitx.fcitx5.android.data.clipboard.sync.SyncImageStaging
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ClipboardBatchTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun singleImagesAndTextOnlyCopiesKeepTheirExistingPaths() {
        assertFalse(ClipboardBatch.needsImages(emptyList<Item<String>>()))
        assertFalse(ClipboardBatch.needsImages(listOf(Item(null, "A"))))
        assertFalse(ClipboardBatch.needsImages(listOf(Item<String>("甲", null))))
        val texts = listOf(Item<String>("甲", null), Item("", null), Item("乙", null))
        assertFalse(ClipboardBatch.needsImages(texts))
        assertEquals(listOf(Text("甲\n乙")), ClipboardBatch.parts(texts) { error("unexpected URI") })
    }

    @Test fun alternatingItemsUseTheSameOrderingAsTheNewestFirstGrid() {
        val items = listOf(Item("甲", null), Item(null, "A"), Item("乙", null), Item(null, "B"))
        val parts = ClipboardBatch.parts(items) { it }
        assertTrue(ClipboardBatch.needsImages(items))
        assertEquals(listOf(Text("甲"), Image("A"), Text("乙"), Image("B")), parts)
        val cards = parts.mapIndexed { index, part -> ClipboardBatch.timestamp(10000L, index) to part }
        val stored = cards.filter { it.second is Text } + cards.filter { it.second is Image }
        assertEquals(parts, stored.sortedByDescending { it.first }.map { it.second })
    }

    @Test fun imagesMayLeadAndOneItemCanCarryBothTextAndAnImage() {
        val both = Item("说明", "B")
        assertTrue(ClipboardBatch.needsImages(listOf(both)))
        assertEquals(listOf(Image("A"), Text("说明"), Image("B")),
            ClipboardBatch.parts(listOf(Item(null, "A"), both)) { it })
    }

    @Test fun duplicatesAreRemovedByUriThenByContentWithoutDroppingText() {
        val reads = mutableListOf<String>()
        val items = listOf(Item(null, "A"), Item("甲", "A"), Item("乙", "alias"), Item(null, "B"))
        val parts = ClipboardBatch.parts(items) {
            reads.add(it)
            if (it == "alias") "A" else it
        }
        assertEquals(listOf("A", "alias", "B"), reads)
        assertEquals(listOf(Image("A"), Text("甲\n乙"), Image("B")), parts)
    }

    @Test fun unavailableImageDoesNotLoseOtherTextOrImages() {
        val items = listOf(Item("甲", "denied"), Item("乙", null), Item(null, "B"))
        assertEquals(listOf(Text("甲\n乙"), Image("B")),
            ClipboardBatch.parts(items) { it.takeUnless { key -> key == "denied" } })
    }

    @Test fun capacityBoundsReadsAndKeepsTrailingText() {
        val items = (1..10).map { Item(if (it == 10) "末尾" else null, it) }
        var reads = 0
        val parts = ClipboardBatch.parts(items) { reads++; it.toString() }
        assertEquals(8, reads)
        assertEquals((1..8).map { Image(it.toString()) } + Text("末尾"), parts)
    }

    @Test fun translatedPhotosExpireWithoutDeletingReceivedImages() {
        val stage = temp.newFolder("staged")
        val dir = temp.newFolder("cards")
        val cutoff = 1_700_000_000_000L
        fun save(local: Boolean, time: Long) = requireNotNull(
            SyncImageStaging.publish(SyncImageStaging.stage(stage, byteArrayOf(1)), dir, "png", { true }, local)
        ).also { check(it.setLastModified(time)) }
        val expired = save(true, cutoff - 60_000)
        val current = save(true, cutoff)
        val other = save(false, cutoff - 60_000)
        assertTrue(SyncImageStaging.expireHistory(dir.listFiles()!!.toList(), cutoff))
        assertFalse(expired.exists())
        assertTrue(current.exists())
        assertTrue(other.exists())
        assertFalse(SyncImageStaging.expireHistory(dir.listFiles()!!.toList(), cutoff))
    }

    @Test fun invalidatedPublicationDiscardsOnlyItsOwnStagingFile() {
        val source = temp.newFolder("stage")
        val target = temp.newFolder("images")
        val old = SyncImageStaging.stage(source, byteArrayOf(1, 2))
        val fresh = SyncImageStaging.stage(source, byteArrayOf(3, 4))
        assertNull(SyncImageStaging.publish(old, target, "png", { false }, history = true))
        assertFalse(old.exists())
        assertTrue(fresh.exists())
        assertTrue(target.listFiles()!!.isEmpty())
        val image = requireNotNull(SyncImageStaging.publish(fresh, target, "png", { true }, history = true))
        assertTrue(image.name.startsWith("history-"))
        assertArrayEquals(byteArrayOf(3, 4), image.readBytes())
    }
}
