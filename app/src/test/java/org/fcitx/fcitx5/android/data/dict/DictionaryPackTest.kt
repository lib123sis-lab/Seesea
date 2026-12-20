// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.dict

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.DeflaterOutputStream
import org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex
import org.fcitx.fcitx5.android.ui.main.settings.PersonalDictionaryImport
import org.junit.Assert.*
import org.junit.Test

class DictionaryPackTest {
    @Test fun readerHandlesWindowBoundariesAndUnsignedOffsets() = withFolder { dir ->
        java.io.RandomAccessFile(File(dir, "windows"), "rw").use { file ->
            val tail = Int.MAX_VALUE + 100L
            file.writeInt(0x00000080)
            file.seek(65535)
            file.write("湖一师".toByteArray(Charsets.UTF_16LE))
            file.seek(tail)
            file.writeByte(42)
            val reader = DictionaryFormats.BinaryReader(file.channel)
            assertEquals(2147483648L, reader.offsetAt(0))
            reader.position(65535)
            assertEquals("湖一师", reader.utf16(6))
            reader.position(tail)
            assertEquals(42, reader.get().toInt())
            assertFalse(reader.hasRemaining())
        }
    }

    @Test fun streamsPastFormerFileCap() = withFolder { dir ->
        val cap = 128 * 1024 * 1024
        fun generated(length: Int) = object : java.io.InputStream() {
            var left = length
            override fun read(): Int = error("bulk copy expected")
            override fun read(buffer: ByteArray, offset: Int, len: Int): Int {
                if (left == 0) return -1
                return minOf(left, len).also { left -= it }
            }
        }
        val file = File(dir, "large")
        DictionaryFormats.copyLimited(generated(cap), file)
        assertEquals(cap.toLong(), file.length())
        assertEquals(cap, DictionaryFormats.map(file).limit())
        val next = File(dir, "next")
        DictionaryFormats.copyLimited(generated(cap + 1), next)
        assertEquals(cap + 1L, next.length())
        DictionaryFormats.copyLimited(generated(7), next)
        assertEquals(7L, next.length())
    }

    @Test fun cancellationStopsCopyAndTextParsingBetweenBlocks() = withFolder { dir ->
        val file = File(dir, "cancelled")
        var polls = 0
        val checkpoint = { if (++polls == 2) throw java.util.concurrent.CancellationException() else Unit }
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            DictionaryFormats.copyLimited(ByteArray(128 * 1024).inputStream(), file, checkCancelled = checkpoint)
        }
        assertEquals(32L * 1024, file.length())
        file.writeText("词\tci\n".repeat(5000))
        polls = 0
        var emitted = 0
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            PersonalDictionaryImport.read(file, checkpoint) { emitted++ }
        }
        assertTrue(emitted in 1 until 5000)
    }

    private fun withFolder(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("pack-test").toFile()
        // use preserves the original test failure if cleanup also fails.
        Closeable {
            try {
                DictionaryPacks.restore(dir, emptyList())
            } finally {
                deleteTestFolder(dir)
            }
        }.use { block(dir) }
    }

    private fun deleteTestFolder(dir: File) {
        if (dir.deleteRecursively()) return
        // On Windows a read-only mapping can outlive its channel and block deletion.
        // Only request collection after a failed delete, once the test block has returned.
        if (File.separatorChar == '\\') {
            System.gc()
            repeat(10) {
                Thread.sleep(25)
                if (dir.deleteRecursively()) return
            }
        }
        fail("Could not remove dictionary test directory: $dir")
    }

    @Test fun deduplicatesPairsNotWordsAndConfirmsHashCollisions() = withFolder { dir ->
        val source = File(dir, "terms")
        val result = DictionaryPack.build(source, "terms") { add ->
            add(UserDictEntry("行", "xing", position = 1))
            add(UserDictEntry("行", "hang"))
            // Aa and BB have identical UTF-8 contentHashCode values.
            add(UserDictEntry("Aa", "abc"))
            add(UserDictEntry("BB", "abc"))
            repeat(5000) { add(UserDictEntry("词$it", "ci")) }
            add(UserDictEntry(" 行 ", "XING"))
            add(UserDictEntry("BB", "abc"))
        }
        assertEquals(DictionaryPack.Summary(5004, 2), result)
        val pack = DictionaryPack.open(source, verify = true)
        assertEquals(1, pack.find("xing", false).single().position)
        assertEquals("行", pack.find("hang", false).single().word)
        assertEquals(listOf("Aa", "BB"), pack.find("abc", false).map { it.word })
    }

    @Test fun largeDictionaryKeepsLateResultsAndDropsRepeatedPairs() = withFolder { dir ->
        val source = File(dir, "many")
        val rows = 1_000_010
        val result = DictionaryPack.build(source, "many") { add ->
            repeat(rows - 2) { add(UserDictEntry("词$it", "ci")) }
            add(UserDictEntry("词0", "ci"))
            add(UserDictEntry("末尾", "mowei"))
        }
        assertEquals(DictionaryPack.Summary(rows - 1, 1), result)
        val pack = DictionaryPack.open(source, verify = false)
        assertEquals("末尾", pack.find("mowei", false).single().word)
        assertEquals(64, pack.find("ci", false).size)
    }

    private fun cell(): ByteArray {
        val data = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
        data.putInt(0x1540).putInt(0x01534344)
        data.putInt(0x120, 1).putInt(0x124, 2)
        data.position(0x1540)
        data.putInt(2)
        fun string(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_16LE)
            data.putShort(bytes.size.toShort()).put(bytes)
        }
        data.putShort(0)
        string("ni")
        data.putShort(1)
        string("hao")
        data.putShort(2).putShort(4).putShort(0).putShort(1)
        for (word in listOf("你好", "拟好")) {
            string(word)
            data.putShort(2).putShort(17)
        }
        return data.array().copyOf(data.position())
    }

    private fun qpyd(offset: Int): ByteArray {
        val body = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        body.put(6).put(4).putFloat(1f).putInt(offset)
        body.put("ni'hao".toByteArray()).put("你好".toByteArray(Charsets.UTF_16LE))
        val stream = ByteArrayOutputStream()
        val header = ByteBuffer.allocate(0x170).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(0x7d1ea609).putInt(0x38, 0x170).putInt(0x44, 1)
        stream.write(header.array())
        DeflaterOutputStream(stream).use { it.write(body.array()) }
        return stream.toByteArray()
    }

    private fun hotCell(): ByteArray {
        val data = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
        data.putInt(0x1540).putInt(0x01534345)
        data.putInt(0x5c, 2).putInt(0x60, 0x1544)
        data.position(0x1544)
        for (kind in listOf(1, 0)) {
            val start = data.position()
            data.putShort(29).put(kind.toByte())
            data.position(start + 17)
            data.putShort(4)
            if (kind == 1) data.putShort(271).putShort(48) else data.put("rc".toByteArray(Charsets.UTF_16LE))
            data.putShort(4).put("热词".toByteArray(Charsets.UTF_16LE))
        }
        val end = data.position()
        data.putInt(0x64, end - 0x1544).putInt(0x6c, end)
        data.putInt(0x74, 1).putInt(0x78, end).putInt(0x7c, 6)
        data.putShort(2).put("忽略".toByteArray(Charsets.UTF_16LE))
        return data.array().copyOf(data.position())
    }

    private fun baidu(mobile: Boolean, alternate: Boolean = false): ByteArray {
        val data = ByteBuffer.allocate(2048).order(ByteOrder.LITTLE_ENDIAN)
        data.put("biptbdsw".toByteArray()).putInt(1)
        data.putInt(0x70, 1)
        data.position(0x350)
        data.putShort(2).putShort(1000).put(byteArrayOf(11, 29, 5, 13))
        data.put("你好".toByteArray(Charsets.UTF_16LE))
        if (mobile) {
            data.putInt(0x250, 1)
        } else {
            data.putInt(0x40, 0x350).putInt(0x44, 12)
            data.putInt(0x74, 1).putInt(0x50, data.position()).putInt(0x54, 6)
            data.putShort(2).putShort(0).put("Hi".toByteArray())
            val code = if (alternate) "ni'hao" else "nihao"
            data.putInt(0x78, 1).putInt(0x60, data.position()).putInt(0x64, 12 + code.length * 2)
            data.putShort(if (alternate) 0 else 5).putShort(0).putShort(if (alternate) 6 else 0)
            data.putShort(2).put(code.toByteArray(Charsets.UTF_16LE)).put("拟好".toByteArray(Charsets.UTF_16LE))
        }
        return data.array().copyOf(data.position())
    }

    @Test fun parseHotCellWithoutSyllableTableAndIgnoreRemovalRecords() = withFolder { dir ->
        val file = File(dir, "raw").apply { writeBytes(hotCell()) }
        val rows = mutableListOf<UserDictEntry>()
        DictionaryFormats.decode(file) { rows.add(it) }
        assertEquals(listOf(UserDictEntry("热词", "reci"), UserDictEntry("热词", "rc")), rows)
    }

    @Test fun baiduDesktopMobileAndMixedVariants() = withFolder { dir ->
        for ((i, bytes) in listOf(baidu(true), baidu(false), baidu(false, true)).withIndex()) {
            val file = File(dir, "source$i").apply { writeBytes(bytes) }
            assertTrue(DictionaryFormats.isBinary(file, file.name))
            val out = File(dir, "pack$i")
            val summary = DictionaryPack.build(out, file.name) { DictionaryFormats.decode(file, it) }
            val pack = DictionaryPack.open(out, true)
            assertEquals(if (i == 0) 1 else 3, summary.accepted)
            assertEquals("你好", pack.find("64426", true).first().word)
            if (i > 0) {
                assertEquals("拟好", pack.find("nihao", false).last().word)
                assertEquals("Hi", pack.find("hi", false).single().word)
            }
        }
    }

    @Test fun rejectInvalidPhraseLengthsAndBaiduBounds() = withFolder { dir ->
        val fixtures = listOf(
            hotCell().apply { this[0x1544] = 22 },
            hotCell().dropLast(1).toByteArray(),
            baidu(true).apply { this[0x354] = 35 },
            baidu(false).apply { this[0x50] = 0 },
            baidu(false, true).dropLast(1).toByteArray()
        )
        for ((i, bytes) in fixtures.withIndex()) {
            val file = File(dir, "source$i").apply { writeBytes(bytes) }
            assertTrue(runCatching { DictionaryFormats.decode(file) {} }.isFailure)
        }
    }

    @Test fun cellHomophonesAndQqPayload() = withFolder { dir ->
        val file = File(dir, "raw")
        val rows = mutableListOf<UserDictEntry>()
        file.writeBytes(cell())
        assertTrue(DictionaryFormats.isBinary(file, "raw"))
        DictionaryFormats.decode(file) { rows.add(it) }
        assertEquals(listOf(UserDictEntry("你好", "nihao"), UserDictEntry("拟好", "nihao")), rows)
        val qq = File(dir, "qq").apply { writeBytes(qpyd(10)) }
        DictionaryFormats.decode(qq) { rows.add(it) }
        assertEquals(rows.first(), rows.last())
    }

    @Test fun rejectTruncationInvalidOffsetsAndExcessBytes() = withFolder { dir ->
        val file = File(dir, "raw")
        for (bytes in listOf(cell().dropLast(1).toByteArray(), qpyd(11), qpyd(10).dropLast(3).toByteArray(), ByteArray(8))) {
            val input = File.createTempFile("test", ".bin", dir).apply { writeBytes(bytes) }
            assertTrue(runCatching { DictionaryFormats.decode(input) {} }.isFailure)
        }
        assertTrue(runCatching { DictionaryFormats.copyLimited(ByteArray(12).inputStream(), file, 11) }.isFailure)
    }

    @Test fun restoreValidatesBothIndicesBeforePublishingAndPreservesManualEntries() = withFolder { dir ->
        val source = File(dir, "fixture")
        val result = DictionaryPack.build(source, "fixture.tsv") { add ->
            add(UserDictEntry("你好", "nihao", position = 3))
            add(UserDictEntry("你好", "nihao"))
            add(UserDictEntry("你好啊", "nihao", position = 1, translation = "Hello"))
            add(UserDictEntry("无效", "nihao", position = 101))
        }
        assertEquals(2, result.skipped)
        DictionaryPacks.restore(dir, listOf(source))
        val manual = UserDictEntry("你好", "nihao", position = 2)
        val index = UserShortcutIndex(emptyList(), listOf(manual))
        val rows = index.personal("nihao")
        assertEquals(listOf("你好啊", "你好"), rows.map { it.value })
        assertEquals(2, rows.last().order)
        assertEquals(rows, index.matches("64426", emptySet(), "nihao"))
        assertTrue(index.matches("64426", emptySet(), "mihao").isEmpty())
        assertEquals(listOf("你好"), index.matches("64426", setOf("你好啊"), null).map { it.value })
        assertEquals("Hello", DictionaryPacks.current.single().translations("你好啊").single().translation)
        val bytes = source.readBytes()
        bytes[20] = (bytes[20].toInt() xor 1).toByte()
        source.writeBytes(bytes)
        assertTrue(runCatching { DictionaryPacks.restore(dir, listOf(source)) }.isFailure)
        assertEquals("你好啊", index.first("nihao"))
        DictionaryPacks.restore(dir, emptyList())
        assertEquals(listOf("你好"), index.personal("nihao").map { it.value })
        assertTrue(DictionaryPacks.activeFiles(dir).isEmpty())
    }

    @Test fun streamsTsvAboveFormerFourMiBLimit() = withFolder { dir ->
        val source = File(dir, "text")
        source.bufferedWriter().use { out ->
            repeat(1100) { out.append("#").append("a".repeat(4096)).append('\n') }
            out.append("你好\tnihao\t1\n")
        }
        assertTrue(source.length() > 4L * 1024 * 1024)
        val pack = File(dir, "test.dpack")
        DictionaryPack.build(pack, "large.tsv") { emit -> PersonalDictionaryImport.read(source, emit) }
        assertEquals("你好", DictionaryPack.open(pack, true).find("64426", true).single().word)
    }
}
