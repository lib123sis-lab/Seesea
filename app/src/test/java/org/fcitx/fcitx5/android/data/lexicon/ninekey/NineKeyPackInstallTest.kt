/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lexicon.ninekey

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 任务 B 的安装状态机：staging → 校验 → 原子替换 → 回执，以及失败时旧包必须原样保留。
 *
 * 全部用真实 `File` 与真实 zip，不碰 `ContentResolver`（SAF 拷贝在
 * `NineKeyDictionaryPacksFragment` 里，属于 Android 层）。`.t9a` 由测试内的
 * 迷你编码器生成（与 `NineKeyAllBinaryTest` 同一格式），避免依赖 25 MB 资产。
 */
class NineKeyPackInstallTest {

    @org.junit.Rule
    @JvmField
    val temp = TemporaryFolder()

    // region fixtures

    private data class PackFiles(val t9a: ByteArray, val idx: String, val manifest: String)

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return buildString(digest.size * 2) { digest.forEach { append("%02x".format(it)) } }
    }

    /**
     * @param entries one key → words; all words go into one bucket spanning the whole `.t9a`
     * @param capacityPerKey manifest schema, normally [NineKeyPackFormats.CAPACITY_PER_KEY]
     */
    private fun packFiles(
        id: String = "penguin-a",
        name: String = "Penguin A",
        capacityPerKey: Int = NineKeyPackFormats.CAPACITY_PER_KEY,
        wordMaxLen: Int = NineKeyPackFormats.WORD_MAX_LEN,
        curatedCount: Int = 2,
        entries: Map<String, List<String>> = mapOf("93" to listOf("微信")),
        idxHeader: String = NineKeyAllIndexHeader.BINARY,
        digestOverride: String? = null,
        bytesOverride: Long? = null,
    ): PackFiles {
        val t9a = encode(entries)
        val prefix = entries.keys.sorted().first()
        val idx = buildString {
            appendLine(idxHeader)
            appendLine("file=${NineKeyPackFormats.T9A_FILE}")
            appendLine("bytes=${t9a.size}")
            appendLine("sha256=00")
            appendLine("bucket=$prefix offset=0 length=${t9a.size} lines=${entries[prefix]!!.size}")
        }
        val idxBytes = idx.toByteArray(Charsets.UTF_8)
        val t9aSha = digestOverride ?: sha256(t9a)
        val idxSha = digestOverride ?: sha256(idxBytes)
        val bytes = bytesOverride ?: (t9a.size.toLong() + idxBytes.size)
        val manifest = """
            {
              "id": "$id",
              "name": "$name",
              "formatVersion": 1,
              "capacityPerKey": $capacityPerKey,
              "wordMaxLen": $wordMaxLen,
              "curatedCount": $curatedCount,
              "t9aSha256": "$t9aSha",
              "idxSha256": "$idxSha",
              "bytes": $bytes
            }
        """.trimIndent()
        return PackFiles(t9a, idx, manifest)
    }

    private fun zip(
        name: String = "pack.zip",
        files: PackFiles,
        withManifest: Boolean = true,
        withT9a: Boolean = true,
        withIdx: Boolean = true,
        extra: Map<String, ByteArray> = emptyMap(),
    ): File {
        val file = temp.newFile(name)
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            if (withManifest) zip.putNextEntry(ZipEntry(NineKeyPackFormats.MANIFEST_FILE))
            if (withManifest) zip.write(files.manifest.toByteArray(Charsets.UTF_8))
            if (withManifest) zip.closeEntry()
            if (withT9a) {
                zip.putNextEntry(ZipEntry(NineKeyPackFormats.T9A_FILE))
                zip.write(files.t9a)
                zip.closeEntry()
            }
            if (withIdx) {
                zip.putNextEntry(ZipEntry(NineKeyPackFormats.IDX_FILE))
                zip.write(files.idx.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            for ((entryName, bytes) in extra) {
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun root(): File = temp.newFolder("ninekey")

    private fun install(root: File, zip: File, expectedId: String? = null) =
        NineKeyPackInstaller.install(root, zip, expectedId) { 1234L }

    // endregion

    @Test
    fun installsValidPack() {
        val root = root()
        val result = install(root, zip(files = packFiles()))
        assertTrue(result is NineKeyPackInstallResult.Installed)
        val installed = result as NineKeyPackInstallResult.Installed
        assertEquals("penguin-a", installed.id)
        val dir = File(root, "penguin-a")
        assertTrue(File(dir, NineKeyPackFormats.T9A_FILE).isFile)
        assertTrue(File(dir, NineKeyPackFormats.IDX_FILE).isFile)
        assertTrue(NineKeyPackStore.receiptFile(root, "penguin-a").isFile)
        // No staging / backup leftovers.
        assertFalse(root.listFiles()!!.any { it.name.startsWith(".") || it.name.endsWith(".old") })
        val entry = NineKeyPackStore.activeInstalled(root)
        assertNotNull(entry)
        assertEquals("penguin-a", entry!!.id)
        assertEquals(1234L, (entry.state as NineKeyPackState.Installed).receipt.installedAtMs)
    }

    @Test
    fun replacesExistingPackAtomically() {
        val root = root()
        install(root, zip(files = packFiles(name = "Penguin A")))
        val second = NineKeyPackInstaller.install(
            root,
            zip(name = "pack2.zip", files = packFiles(name = "Penguin A v2")),
        ) { 9999L }
        assertTrue(second is NineKeyPackInstallResult.Installed)
        val entry = NineKeyPackStore.activeInstalled(root)!!
        assertEquals("Penguin A v2", entry.manifest!!.name)
        assertEquals(9999L, (entry.state as NineKeyPackState.Installed).receipt.installedAtMs)
        assertFalse(File(root, "penguin-a.old").exists())
    }

    @Test
    fun rejectsExpectedIdMismatchWithoutTouchingDisk() {
        val root = root()
        val result = install(root, zip(files = packFiles(id = "penguin-a")), expectedId = "penguin-b")
        assertEquals(
            NineKeyPackInstallResult.ManifestRejected(NineKeyPackReject.BAD_ID),
            result
        )
        assertNull(NineKeyPackStore.activeInstalled(root))
        assertFalse(File(root, "penguin-a").exists())
    }

    @Test
    fun rejectsUnexpectedZipEntry() {
        val root = root()
        val result = install(
            root,
            zip(files = packFiles(), extra = mapOf("res/raw/evil.sh" to byteArrayOf(1, 2, 3))),
        )
        assertEquals(
            NineKeyPackInstallResult.ZipRejected(NineKeyPackZipReject.UNEXPECTED_ENTRY),
            result
        )
        assertTrue(NineKeyPackStore.entries(root).isEmpty())
    }

    @Test
    fun rejectsZipWithoutManifest() {
        val root = root()
        val result = install(root, zip(files = packFiles(), withManifest = false))
        assertEquals(
            NineKeyPackInstallResult.ZipRejected(NineKeyPackZipReject.MISSING_MANIFEST),
            result
        )
    }

    @Test
    fun rejectsManifestWithUnsupportedCapacity() {
        val root = root()
        val result = install(root, zip(files = packFiles(capacityPerKey = 16)))
        assertEquals(
            NineKeyPackInstallResult.ManifestRejected(NineKeyPackReject.UNSUPPORTED_CAPACITY),
            result
        )
    }

    @Test
    fun rejectsPayloadWithWrongDigest() {
        val root = root()
        val result = install(root, zip(files = packFiles(digestOverride = "0".repeat(64))))
        assertEquals(
            NineKeyPackInstallResult.PayloadRejected(NineKeyPackProblem.T9A_SHA256_MISMATCH),
            result
        )
    }

    @Test
    fun rejectsPayloadWithSizeMismatch() {
        val root = root()
        val result = install(root, zip(files = packFiles(bytesOverride = 1L)))
        assertEquals(
            NineKeyPackInstallResult.PayloadRejected(NineKeyPackProblem.SIZE_MISMATCH),
            result
        )
    }

    @Test
    fun rejectsNonBinaryIndex() {
        val root = root()
        val result = install(
            root,
            zip(files = packFiles(idxHeader = NineKeyAllIndexHeader.TEXT)),
        )
        assertEquals(
            NineKeyPackInstallResult.PayloadRejected(NineKeyPackProblem.IDX_NOT_BINARY),
            result
        )
    }

    @Test
    fun rejectsUnreadableZip() {
        val root = root()
        val missing = File(temp.root, "absent.zip")
        assertEquals(
            NineKeyPackInstallResult.ZipRejected(NineKeyPackZipReject.UNREADABLE),
            NineKeyPackInstaller.install(root, missing)
        )
        // A truncated zip: the local header is cut short, so ZipInputStream throws EOFException
        // while reading it (a random-byte file would be read as "empty zip" instead).
        val valid = zip(name = "valid.zip", files = packFiles()).readBytes()
        val truncated = temp.newFile("truncated.zip").apply { writeBytes(valid.copyOf(8)) }
        assertEquals(
            NineKeyPackInstallResult.ZipRejected(NineKeyPackZipReject.UNREADABLE),
            NineKeyPackInstaller.install(root, truncated)
        )
    }

    @Test
    fun failedUpgradeKeepsPreviousPack() {
        val root = root()
        install(root, zip(files = packFiles(name = "Penguin A")))
        val failed = install(root, zip(name = "bad.zip", files = packFiles(digestOverride = "0".repeat(64))))
        assertTrue(failed is NineKeyPackInstallResult.PayloadRejected)
        val entry = NineKeyPackStore.activeInstalled(root)
        assertNotNull(entry)
        assertEquals("Penguin A", entry!!.manifest!!.name)
        assertTrue(File(root, "penguin-a").isDirectory)
        assertFalse(File(root, "penguin-a.old").exists())
    }

    @Test
    fun missingReceiptBreaksInstallAndFallsBack() {
        val root = root()
        install(root, zip(files = packFiles()))
        assertTrue(NineKeyPackStore.receiptFile(root, "penguin-a").delete())
        val entry = NineKeyPackStore.describe(root, "penguin-a")!!
        assertEquals(
            NineKeyPackState.Broken(NineKeyPackStateProblem.NoReceipt),
            entry.state
        )
        assertNull(NineKeyPackStore.activeInstalled(root))
    }

    @Test
    fun truncatedPayloadBreaksInstallAndFallsBack() {
        val root = root()
        install(root, zip(files = packFiles()))
        // Simulate a half-written / tampered file after receipt verification.
        val t9a = File(File(root, "penguin-a"), NineKeyPackFormats.T9A_FILE)
        t9a.writeBytes(t9a.readBytes() + byteArrayOf(0))
        val entry = NineKeyPackStore.describe(root, "penguin-a")!!
        assertEquals(
            NineKeyPackState.Broken(NineKeyPackStateProblem.ReceiptSizeMismatch),
            entry.state
        )
        assertNull(NineKeyPackStore.activeInstalled(root))
    }

    @Test
    fun deleteRemovesPackReceiptAndBackup() {
        val root = root()
        install(root, zip(files = packFiles()))
        File(root, "penguin-a.old").mkdirs()
        assertTrue(NineKeyPackStore.delete(root, "penguin-a"))
        assertTrue(NineKeyPackStore.entries(root).isEmpty())
        assertFalse(NineKeyPackStore.receiptFile(root, "penguin-a").exists())
        assertFalse(File(root, "penguin-a.old").exists())
        assertFalse(NineKeyPackStore.delete(root, "penguin-a"))
        // Path traversal must never be forwarded to File.deleteRecursively.
        assertFalse(NineKeyPackStore.delete(root, "../escape"))
    }

    @Test
    fun entriesIgnoreStagingBackupAndBadIds() {
        val root = root()
        install(root, zip(files = packFiles()))
        File(root, ".staging-dead").mkdirs()
        File(root, "penguin-a.old").mkdirs()
        File(root, "BAD NAME").mkdirs()
        val entries = NineKeyPackStore.entries(root)
        assertEquals(listOf("penguin-a"), entries.map { it.id })
    }

    @Test
    fun newestValidPackIsActive() {
        val root = root()
        NineKeyPackInstaller.install(root, zip(files = packFiles(id = "penguin-a"))) { 100L }
        NineKeyPackInstaller.install(root, zip(name = "b.zip", files = packFiles(id = "penguin-b"))) { 200L }
        assertEquals("penguin-b", NineKeyPackStore.activeInstalled(root)!!.id)
        // A broken newer pack must not shadow the older working one.
        NineKeyPackInstaller.install(root, zip(name = "c.zip", files = packFiles(id = "penguin-c"))) { 300L }
        NineKeyPackStore.receiptFile(root, "penguin-c").delete()
        assertEquals("penguin-b", NineKeyPackStore.activeInstalled(root)!!.id)
    }

    // region mini `.t9a` encoder (v1, uncompressed sections)

    private object NineKeyAllIndexHeader {
        const val TEXT = "#t9-all-idx v1"
        const val BINARY = "#t9-all-idx v2"
    }

    private fun encode(entries: Map<String, List<String>>): ByteArray {
        val sorted = entries.toSortedMap()
        val words = sorted.values.flatten()
        val chars = words.flatMap { word -> word.map { it.code } }.distinct().sorted()
        val charBits = if (chars.size <= 1) 1 else 32 - Integer.numberOfLeadingZeros(chars.size - 1)
        val indexOf = HashMap<Int, Int>().also { map ->
            chars.forEachIndexed { index, code -> map[code] = index }
        }

        val keySection = ByteArrayOutputStream()
        var previousKey = ""
        var previousFirst = 0
        var firstWord = 0
        for ((key, list) in sorted) {
            var common = 0
            while (common < previousKey.length && common < key.length &&
                previousKey[common] == key[common]
            ) {
                common++
            }
            val suffix = key.substring(common)
            keySection.write(common)
            keySection.write(suffix.length)
            var position = 0
            while (position < suffix.length) {
                val high = suffix[position] - '0'
                val low = if (position + 1 < suffix.length) suffix[position + 1] - '0' else 0
                keySection.write((high shl 4) or low)
                position += 2
            }
            writeVarint(keySection, firstWord - previousFirst)
            keySection.write(list.size)
            previousKey = key
            previousFirst = firstWord
            firstWord += list.size
        }

        val pool = ByteArrayOutputStream()
        pool.write(charBits)
        writeU16(pool, chars.size)
        for (code in chars) writeU32(pool, code)
        val bits = BitWriter()
        for (word in words) bits.write(word.length - 1, 2)
        bits.align()
        for (word in words) {
            for (ch in word) bits.write(indexOf[ch.code]!!, charBits)
        }
        bits.align()
        pool.write(bits.toByteArray())

        val keyBytes = keySection.toByteArray()
        val poolBytes = pool.toByteArray()
        val header = ByteArrayOutputStream().apply {
            write("T9A1".toByteArray(Charsets.US_ASCII))
            writeU16(this, 1)
            writeU16(this, 0)
            writeU32(this, sorted.size)
            writeU32(this, words.size)
            writeU32(this, keyBytes.size)
            writeU32(this, poolBytes.size)
            writeU32(this, keyBytes.size)
            writeU32(this, poolBytes.size)
        }
        return header.toByteArray() + keyBytes + poolBytes
    }

    private class BitWriter {
        private val out = ByteArrayOutputStream()
        private var accumulator = 0
        private var bits = 0

        fun write(value: Int, width: Int) {
            for (shift in width - 1 downTo 0) {
                accumulator = (accumulator shl 1) or ((value ushr shift) and 1)
                bits++
                if (bits == 8) {
                    out.write(accumulator)
                    accumulator = 0
                    bits = 0
                }
            }
        }

        fun align() {
            if (bits == 0) return
            out.write(accumulator shl (8 - bits))
            accumulator = 0
            bits = 0
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Int) {
        var remaining = value
        while (remaining >= 0x80) {
            out.write((remaining and 0x7F) or 0x80)
            remaining = remaining ushr 7
        }
        out.write(remaining)
    }

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }

    private fun writeU32(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    // endregion
}
