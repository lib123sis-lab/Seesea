// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class HandwritingPackFilesTest {
    private val specs = listOf(
        HandwritingModelStore.Spec("rec.onnx", 4L, "0".repeat(64)),
        HandwritingModelStore.Spec("characters.txt", 3L, "0".repeat(64)),
    )

    private fun tempDir(): File = Files.createTempDirectory("handwriting-pack").toFile()

    private fun write(dir: File, name: String, bytes: Int) {
        val file = File(dir, name)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(bytes))
    }

    @Test
    fun exactByteSizesCompleteThePack() {
        val dir = tempDir()
        write(dir, "rec.onnx", 4)
        write(dir, "characters.txt", 3)
        assertTrue(HandwritingPackFiles.complete(dir, specs))
        assertEquals(7L, HandwritingPackFiles.bytes(dir, specs))
    }

    @Test
    fun wrongSizeOrMissingFileRejectsThePack() {
        val dir = tempDir()
        write(dir, "rec.onnx", 4)
        write(dir, "characters.txt", 4)
        assertFalse(HandwritingPackFiles.complete(dir, specs))
        write(dir, "characters.txt", 3)
        assertTrue(HandwritingPackFiles.complete(dir, specs))
        File(dir, "characters.txt").delete()
        assertFalse(HandwritingPackFiles.complete(dir, specs))
    }

    @Test
    fun anEmptyCatalogueNeverCountsAsInstalled() {
        val dir = tempDir()
        assertFalse(HandwritingPackFiles.complete(dir, emptyList()))
        assertEquals(0L, HandwritingPackFiles.bytes(dir, emptyList()))
    }

    /**
     * §14.3: the high-precision pack is independent — a complete hi directory installs the model
     * even when the regular download directory was never populated.
     */
    @Test
    fun theHighPrecisionDirectoryStandsOnItsOwn() {
        val highPrecision = tempDir()
        val regular = tempDir()
        write(highPrecision, "rec.onnx", 4)
        write(highPrecision, "characters.txt", 3)
        assertTrue(HandwritingPackFiles.complete(highPrecision, specs))
        assertFalse(HandwritingPackFiles.complete(regular, specs))
        assertEquals(0L, HandwritingPackFiles.bytes(regular, specs))
        write(regular, "rec.onnx", 4)
        write(regular, "characters.txt", 3)
        assertTrue(HandwritingPackFiles.complete(regular, specs))
        assertTrue(HandwritingPackFiles.complete(highPrecision, specs))
    }
}
