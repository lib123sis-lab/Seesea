/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * 诊断并入「导出使用者资料」的回归规格（纯 JVM，无 Android 运行时）。
 *
 * 覆盖：诊断条目落在 `entries/diagnostics/` 根下、文件名白名单、空 map 不产生目录、
 * 导入侧可 inspect 但没有任何恢复消费者（诊断只随包走，不回写设备）。
 */
class DiagnosticsBackupExportTest {

    private val metadata = BackupMetadata(
        applicationId = "org.fcitx.fcitx5.android",
        versionName = "0.5.8",
        versionCode = 50800L,
        exportedAt = 1_700_000_000_000L,
    )

    private val fiveDiagnostics = linkedMapOf(
        "diagnostics.txt" to "Adelie Penguin IME diagnostics\n".toByteArray(),
        "crash-records.txt" to "no crash or feature-failure records\n".toByteArray(),
        "learning.txt" to "records=3\nretracted=1\n".toByteArray(),
        "settings.txt" to "nine_key_dp_sentences=true\n".toByteArray(),
        "main-stall.txt" to "stall=170ms\n".toByteArray(),
    )

    @Test
    fun diagnosticsEntriesLandUnderDiagnosticsRoot() = withTempDirs { external, cache ->
        val prepared = prepare(external, cache, diagnostics = { fiveDiagnostics })
        try {
            val names = zipEntryNames(prepared.archive)
            fiveDiagnostics.keys.forEach { name ->
                assertTrue(
                    "zip 应含 entries/diagnostics/$name，实际：$names",
                    names.contains("entries/diagnostics/$name"),
                )
            }
            assertEquals(
                "每个诊断文件都应在清单里登记为 DIAGNOSTICS 根",
                5,
                prepared.manifest.entries.count { it.root == BackupRoot.DIAGNOSTICS },
            )
            assertTrue(prepared.manifest.modules.contains(BackupModule.USER_CONTENT))
            assertEquals(
                "诊断文件必须落在 USER_CONTENT 模块下",
                BackupModule.USER_CONTENT,
                BackupRoot.DIAGNOSTICS.module,
            )
        } finally {
            prepared.close()
        }
    }

    @Test
    fun diagnosticNamesAreValidatedAndRejected() = withTempDirs { external, cache ->
        val rejects = listOf(
            "nested/name.txt",          // 目录分隔符
            "with space.txt",           // 空格
            "x".repeat(65),             // 超 64 字符
            "",                         // 空名
            "diagnostics\u0000.txt",    // 控制字符
        )
        for (name in rejects) {
            val thrown = assertThrows(
                "非法名单「$name」必须被拒绝",
                IllegalArgumentException::class.java,
            ) {
                prepare(external, cache, diagnostics = { linkedMapOf(name to "x".toByteArray()) })
                    .close()
            }
            assertTrue(
                "拒绝原因应指向文件名：${thrown.message}",
                thrown.message.orEmpty().contains("诊断文件名不合法"),
            )
        }
    }

    @Test
    fun emptyDiagnosticsLeaveNoDirectory() = withTempDirs { external, cache ->
        val prepared = prepare(external, cache, diagnostics = { emptyMap() })
        try {
            val names = zipEntryNames(prepared.archive)
            assertFalse(
                "空 diagnostics 不应写出目录或占位文件，实际：$names",
                names.any { it.startsWith("entries/diagnostics/") },
            )
            assertEquals(0, prepared.manifest.entries.count { it.root == BackupRoot.DIAGNOSTICS })
        } finally {
            prepared.close()
        }
    }

    @Test
    fun diagnosticsSurviveImportInspection() = withTempDirs { external, cache ->
        val prepared = prepare(external, cache, diagnostics = { fiveDiagnostics })
        try {
            val archiveBytes = prepared.archive.readBytes()
            val imported = BackupImportPreparation.prepare(
                archiveBytes.inputStream(),
                cache,
                metadata.applicationId,
            )
            try {
                val diagnostics = imported.inspected.manifest.entries
                    .filter { it.root == BackupRoot.DIAGNOSTICS }
                assertEquals(5, diagnostics.size)
                diagnostics.forEach { entry ->
                    val file = imported.inspected.files["entries/diagnostics/${entry.path}"]
                    assertTrue("导入应解出诊断文件 ${entry.path}", file != null && file.isFile)
                    assertEquals(
                        "诊断内容必须逐字节一致",
                        fiveDiagnostics.getValue(entry.path).toList(),
                        file!!.readBytes().toList(),
                    )
                }
            } finally {
                imported.close()
            }
        } finally {
            prepared.close()
        }
    }

    /**
     * 诊断只属于导出包：恢复端只能消费明确列出的根，`DIAGNOSTICS` 不得出现任何恢复代码里。
     * 用源码扫描表达这一契约（纯 JVM 无法构造 Android 恢复上下文）。
     */
    @Test
    fun diagnosticsRootHasNoRestoreConsumer() {
        val backupDir = File(repoRoot(), "app/src/main/java/org/fcitx/fcitx5/android/data/backup")
        val mentions = backupDir.listFiles().orEmpty()
            .filter { it.isFile && it.extension == "kt" }
            .filter { file -> Regex("""\bDIAGNOSTICS\b""").containsMatchIn(file.readText()) }
            .map { it.name }
            .toSet()
        assertEquals(
            "只有清单定义与导出写入可以引用 DIAGNOSTICS，恢复端必须忽略它",
            setOf("BackupManifest.kt", "BackupExportPreparation.kt"),
            mentions,
        )
    }

    @Test
    fun closingAnExportWithDiagnosticsReleasesTheStagingDirectory() = withTempDirs { external, cache ->
        val prepared = prepare(external, cache) {
            linkedMapOf("diagnostics.txt" to "counts\n".toByteArray())
        }
        try {
            prepared.close()
        } catch (e: IOException) {
            fail("close() 必须释放 staging 目录，实际：${e.message}")
        }
        assertTrue("暂存目录必须释放", cache.listFiles().orEmpty().isEmpty())
        prepared.close()
    }

    @Test
    fun failureAfterDiagnosticGenerationCleansOnlyOwnedFiles() = withTempDirs { external, cache ->
        val unrelated = File(cache, "user-file").apply { writeText("keep") }
        assertThrows(IllegalStateException::class.java) {
            BackupExportPreparation.prepare(external, cache, metadata, setOf(BackupModule.USER_CONTENT),
                { error("unexpected") }, { error("unexpected") },
                pinnedClipboard = { throw IllegalStateException("synthetic") },
                diagnostics = { mapOf("diagnostics.txt" to "synthetic".toByteArray()) })
        }
        assertEquals("keep", unrelated.readText())
        assertEquals(setOf("user-file"), cache.list().orEmpty().toSet())
    }

    @Test
    fun archiveNameDiagnosticDoesNotCollideWithArchiveAndCloses() = withTempDirs { external, cache ->
        val prepared = prepare(external, cache) { mapOf("archive.zip" to "synthetic".toByteArray()) }
        ZipInputStream(prepared.archive.inputStream()).use { zip ->
            var found = false
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "entries/diagnostics/archive.zip") {
                    assertEquals("synthetic", zip.readBytes().toString(Charsets.UTF_8))
                    found = true
                }
                zip.closeEntry()
            }
            assertTrue(found)
        }
        prepared.close()
        assertTrue(cache.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun closingWithUnknownFilePreservesIt() = withTempDirs { external, cache ->
        val prepared = prepare(external, cache) { mapOf("diagnostics.txt" to "synthetic".toByteArray()) }
        val unknown = File(prepared.archive.parentFile, "unrelated-user-file").apply { writeText("keep") }
        assertThrows(IOException::class.java) { prepared.close() }
        assertEquals("keep", unknown.readText())
    }

    @Test
    fun replacedDiagnosticSymlinkNeverDeletesItsTarget() = withTempDirs { external, cache ->
        val target = File(external, "synthetic-target").apply { writeText("keep") }
        var checks = 0
        try {
            BackupExportPreparation.prepare(external, cache, metadata, setOf(BackupModule.USER_CONTENT),
                { error("unexpected") }, { error("unexpected") }, checkCancelled = {
                    if (++checks == 2) {
                        val owned = cache.listFiles().orEmpty().single().listFiles().orEmpty()
                            .single { it.name.startsWith("diagnostic-") }
                        assertTrue(owned.delete())
                        try { java.nio.file.Files.createSymbolicLink(owned.toPath(), target.toPath()) }
                        catch (e: UnsupportedOperationException) { org.junit.Assume.assumeNoException(e) }
                        catch (e: IOException) { org.junit.Assume.assumeNoException(e) }
                        catch (e: SecurityException) { org.junit.Assume.assumeNoException(e) }
                        throw java.util.concurrent.CancellationException("synthetic")
                    }
                }, diagnostics = { mapOf("diagnostics.txt" to "synthetic".toByteArray()) })
            fail("cancellation expected")
        } catch (_: java.util.concurrent.CancellationException) { }
        assertEquals("keep", target.readText())
        val remaining = cache.listFiles().orEmpty().single()
        assertTrue(remaining.listFiles().orEmpty().any { java.nio.file.Files.isSymbolicLink(it.toPath()) })
    }
    // ---- helpers --------------------------------------------------------


    private fun prepare(
        external: File,
        cache: File,
        diagnostics: () -> Map<String, ByteArray>,
    ): BackupExportPreparation.Prepared = BackupExportPreparation.prepare(
        externalFiles = external,
        cache = cache,
        metadata = metadata,
        modules = setOf(BackupModule.USER_CONTENT),
        preferences = { ByteArray(0) },
        inventory = { ByteArray(0) },
        diagnostics = diagnostics,
    )

    private fun zipEntryNames(archive: File): List<String> {
        val names = ArrayList<String>()
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                names.add(entry.name)
                zip.closeEntry()
            }
        }
        return names
    }

    private fun withTempDirs(block: (external: File, cache: File) -> Unit) {
        val base = java.nio.file.Files.createTempDirectory("diag-export-test").toFile()
        try {
            val external = File(base, "external").apply { mkdirs() }
            val cache = File(base, "cache").apply { mkdirs() }
            block(external, cache)
        } finally {
            base.deleteRecursively()
        }
    }

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            if (File(dir, "app/src/main/assets").isDirectory) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("repo root not found from ${System.getProperty("user.dir")}")
    }
}
