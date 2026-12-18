// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.*
import org.junit.Assert.*
import org.junit.Test

class BackupPinnedClipboardTest {
    @Test fun onlyLivePinsAreExportedWithoutSensitiveContentFiltering() {
        val input = listOf(
            BackupPinnedClipboard.Item("普通历史", false, false, 4, "text/plain", false),
            BackupPinnedClipboard.Item("已删钉住", true, true, 5, "text/plain", false),
            BackupPinnedClipboard.Item("我的常用短语", true, false, 2, "text/plain", false),
            BackupPinnedClipboard.Item("合成验证码123456", true, false, 3, "text/plain", true))
        val bytes = BackupPinnedClipboard.encode(input)
        val result = BackupPinnedClipboard.decode(bytes)
        assertEquals(listOf("我的常用短语", "合成验证码123456"), result.map { it.text })
        assertTrue(result.all { it.pinned && !it.deleted })
        assertTrue(result.last().sensitive)
        assertEquals(3L, result.last().timestamp)
        assertArrayEquals(bytes, BackupPinnedClipboard.encode(result))
    }
    private fun rejects(block: () -> Unit) {
        try { block(); fail("must reject") } catch (_: IllegalArgumentException) { }
    }
    @Test fun rejectsUnknownSchemaMalformedUtf8AndNonPinnedPayloads() {
        rejects { BackupPinnedClipboard.decode("{\"schemaVersion\":9,\"entries\":[]}".toByteArray()) }
        rejects { BackupPinnedClipboard.decode(byteArrayOf(0xc3.toByte(), 0x28)) }
        val json = String(BackupPinnedClipboard.encode(listOf(
            BackupPinnedClipboard.Item("s", true, false, 0, "text/plain", false))), Charsets.UTF_8)
        rejects { BackupPinnedClipboard.decode(json.replace("\"pinned\":true", "\"pinned\":false").toByteArray()) }
        rejects { BackupPinnedClipboard.decode(json.replace("\"deleted\":false", "\"deleted\":true").toByteArray()) }
        rejects { BackupPinnedClipboard.decode(ByteArray(2 * 1024 * 1024 + 1)) }
    }
    @Test fun largePinsFailRatherThanSilentlyDroppingContent() {
        rejects { BackupPinnedClipboard.encode(listOf(
            BackupPinnedClipboard.Item("中".repeat(1024 * 1024), true, false, 0, "text/plain", false))) }
        rejects { BackupPinnedClipboard.encode(List(10001) {
            BackupPinnedClipboard.Item("s", true, false, it.toLong(), "text/plain", false) }) }
    }
}
