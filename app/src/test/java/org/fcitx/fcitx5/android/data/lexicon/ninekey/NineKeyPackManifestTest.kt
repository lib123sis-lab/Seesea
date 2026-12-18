/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.lexicon.ninekey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import org.junit.rules.TemporaryFolder

/**
 * 任务 B 的纯函数部分：`ninekey-pack/v1` 清单解析与安装回执。
 *
 * 这两块决定了「什么包能装」和「装完还算不算数」，所以拒绝原因必须逐条可辨
 * （[NineKeyPackReject]），而不是笼统的「坏包」。不涉及 Android。
 */
class NineKeyPackManifestTest {

    @org.junit.Rule
    @JvmField
    val temp = TemporaryFolder()

    private fun sha(ch: Char) = ch.toString().repeat(64)

    private fun manifestJson(
        id: String = "penguin-a",
        name: String = "Penguin A",
        formatVersion: Int = 1,
        capacityPerKey: Int = 40,
        wordMaxLen: Int = 10,
        curatedCount: Int = 369,
        t9aSha: String = sha('a'),
        idxSha: String = sha('b'),
        bytes: Long = 1024L,
    ): String = """
        {
          "id": "$id",
          "name": "$name",
          "formatVersion": $formatVersion,
          "capacityPerKey": $capacityPerKey,
          "wordMaxLen": $wordMaxLen,
          "curatedCount": $curatedCount,
          "t9aSha256": "$t9aSha",
          "idxSha256": "$idxSha",
          "bytes": $bytes
        }
    """.trimIndent()

    private fun parsed(json: String, expectedId: String? = null): NineKeyPackManifest? =
        (NineKeyPackManifest.parse(json, expectedId) as? NineKeyPackManifestResult.Parsed)?.manifest

    private fun reject(json: String, expectedId: String? = null): NineKeyPackReject? =
        (NineKeyPackManifest.parse(json, expectedId) as? NineKeyPackManifestResult.Rejected)?.reason

    @Test
    fun parsesValidManifest() {
        val manifest = parsed(manifestJson())
        assertNotNull(manifest)
        assertEquals("penguin-a", manifest!!.id)
        assertEquals("Penguin A", manifest.name)
        assertEquals(1, manifest.formatVersion)
        assertEquals(40, manifest.capacityPerKey)
        assertEquals(10, manifest.wordMaxLen)
        assertEquals(369, manifest.curatedCount)
        assertEquals(sha('a'), manifest.t9aSha256)
        assertEquals(1024L, manifest.bytes)
    }

    @Test
    fun normalizesUppercaseDigests() {
        val manifest = parsed(manifestJson(t9aSha = "A".repeat(64), idxSha = "B".repeat(64)))
        assertEquals("a".repeat(64), manifest!!.t9aSha256)
        assertEquals("b".repeat(64), manifest.idxSha256)
    }

    @Test
    fun rejectsMalformedJson() {
        assertEquals(NineKeyPackReject.MALFORMED_JSON, reject("{"))
    }

    @Test
    fun rejectsMissingField() {
        val json = manifestJson().replace("\"name\": \"Penguin A\",", "")
        assertEquals(NineKeyPackReject.MISSING_FIELD, reject(json))
    }

    @Test
    fun rejectsBadId() {
        assertEquals(NineKeyPackReject.BAD_ID, reject(manifestJson(id = "Penguin-A")))
        assertEquals(NineKeyPackReject.BAD_ID, reject(manifestJson(id = "../escape")))
        assertEquals(NineKeyPackReject.BAD_ID, reject(manifestJson(id = "")))
    }

    @Test
    fun rejectsExpectedIdMismatch() {
        // 已存在同名包时，导入的 zip 不允许静默改成别的 id。
        assertEquals(NineKeyPackReject.BAD_ID, reject(manifestJson(id = "penguin-a"), "penguin-b"))
        assertNotNull(parsed(manifestJson(id = "penguin-a"), "penguin-a"))
    }

    @Test
    fun rejectsUnsupportedFormatVersion() {
        assertEquals(
            NineKeyPackReject.UNSUPPORTED_FORMAT_VERSION,
            reject(manifestJson(formatVersion = 2))
        )
    }

    @Test
    fun rejectsUnsupportedCapacity() {
        assertEquals(
            NineKeyPackReject.UNSUPPORTED_CAPACITY,
            reject(manifestJson(capacityPerKey = 16))
        )
    }

    @Test
    fun rejectsUnsupportedWordLength() {
        assertEquals(
            NineKeyPackReject.UNSUPPORTED_WORD_LEN,
            reject(manifestJson(wordMaxLen = 8))
        )
    }

    @Test
    fun rejectsBadDigest() {
        assertEquals(NineKeyPackReject.BAD_SHA256, reject(manifestJson(t9aSha = "abc")))
        assertEquals(NineKeyPackReject.BAD_SHA256, reject(manifestJson(idxSha = "z".repeat(64))))
    }

    @Test
    fun rejectsNonPositiveBytes() {
        assertEquals(NineKeyPackReject.BAD_BYTES, reject(manifestJson(bytes = 0L)))
    }

    @Test
    fun receiptRoundTrips() {
        val root = temp.newFolder("root")
        val manifest = parsed(manifestJson())!!
        val file = NineKeyPackReceipt.write(root, manifest, 900L, 124L, 1234L)
        assertTrue(file.isFile)
        assertEquals("penguin-a.sha256", file.name)
        val receipt = NineKeyPackReceipt.read(file)
        assertNotNull(receipt)
        assertEquals("penguin-a", receipt!!.id)
        assertEquals(900L, receipt.t9aBytes)
        assertEquals(124L, receipt.idxBytes)
        assertEquals(1024L, receipt.totalBytes)
        assertEquals(1234L, receipt.installedAtMs)
    }

    @Test
    fun receiptRejectsTruncatedOrForeignFile() {
        assertNull(NineKeyPackReceipt.parse(""))
        assertNull(NineKeyPackReceipt.parse("ninekey-pack-receipt/v1\nid=penguin-a\n"))
        assertNull(NineKeyPackReceipt.parse(NineKeyPackReceipt::class.java.name))
    }

    @Test
    fun receiptRejectsUnknownHeader() {
        val raw = "ninekey-pack-receipt/v2\nid=penguin-a\nt9aSha256=${sha('a')}\n" +
            "idxSha256=${sha('b')}\nt9aBytes=1\nidxBytes=1\nbytes=2\ninstalledAt=1\n"
        assertNull(NineKeyPackReceipt.parse(raw))
    }

    @Test
    fun receiptSkipsCommentsAndBlankLines() {
        val raw = "# generated\n\nninekey-pack-receipt/v1\n" +
            "# digests copied from the manifest\n" +
            "id=penguin-a\nt9aSha256=${sha('a')}\nidxSha256=${sha('b')}\n" +
            "t9aBytes=1\nidxBytes=1\nbytes=2\ninstalledAt=1\n"
        assertNotNull(NineKeyPackReceipt.parse(raw))
    }
}
