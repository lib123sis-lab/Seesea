// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import java.io.File
import java.io.InputStream

/** Compare the bytes actually published, even for providers that silently short-write. */
internal object BackupSlot {
    const val FILE_NAME = "Seesea-user-data.zip"
    private const val LIMIT = 1056L * 1024 * 1024

    private val numbered = Regex("""Seesea-user-data ?\([0-9]+\)\.zip""")
    fun numberedCopy(name: String?) = name != null && numbered.matches(name)

    fun verify(source: File, open: () -> InputStream) {
        source.inputStream().buffered().use { expected ->
            open().buffered().use { actual ->
                val a = ByteArray(65536)
                val b = ByteArray(a.size)
                while (true) {
                    val n = expected.read(a)
                    if (n < 0) {
                        check(actual.read() == -1) { "备份写入不完整" }
                        return
                    }
                    var offset = 0
                    while (offset < n) {
                        val count = actual.read(b, offset, n - offset)
                        check(count > 0) { "备份写入不完整" }
                        offset += count
                    }
                    check(a.contentEquals(b)) { "备份回读校验失败" }
                }
            }
        }
    }

    /** Keep the previous bytes only until the new document has been verified. */
    fun replace(cache: File, source: File, open: () -> InputStream,
                known: (File) -> Boolean, write: (File) -> Unit) {
        val rollback = File.createTempFile("rollback-", ".tmp", cache)
        var keep = false
        try {
            open().use { input -> rollback.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var size = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    size += n
                    require(n > 0 && size <= LIMIT) { "无法验证同名文件" }
                    out.write(buffer, 0, n)
                }
            } }
            check(known(rollback)) { "同名文件不是可替换的 Seesea 备份" }
            try {
                write(source)
                verify(source, open)
            } catch (failure: Exception) {
                try {
                    write(rollback)
                    verify(rollback, open)
                } catch (restore: Exception) {
                    keep = true
                    failure.addSuppressed(restore)
                }
                throw failure
            }
        } finally {
            if (!keep) rollback.delete()
        }
    }
}
