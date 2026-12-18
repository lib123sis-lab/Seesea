/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.data.backup.BackupExportPreparation
import org.fcitx.fcitx5.android.data.backup.BackupMetadata
import org.fcitx.fcitx5.android.data.backup.BackupModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipInputStream

/** Legacy backup payload isolation and removal of diagnostic settings. */
class DiagnosticsPrivacyContractTest {

    private val metadata = BackupMetadata(
        applicationId = "org.fcitx.fcitx5.android",
        versionName = "0.5.8",
        versionCode = 50800L,
        exportedAt = 1_700_000_000_000L,
    )

    @Test
    fun exporterNeverSweepsFilesOutsideTheCatalogue() {
        val base = java.nio.file.Files.createTempDirectory("diag-privacy").toFile()
        try {
            val external = File(base, "external").apply { mkdirs() }
            val cache = File(base, "cache").apply { mkdirs() }
            val sentinel = "SENTINEL-CLIPBOARD-BODY-4f1d"
            File(external, "data/clipboard").mkdirs()
            File(external, "data/clipboard/clip.txt").writeText(sentinel)
            File(external, "data/pinyin").mkdirs()
            File(external, "data/pinyin/private-note.txt").writeText("history $sentinel")

            val prepared = BackupExportPreparation.prepare(
                externalFiles = external,
                cache = cache,
                metadata = metadata,
                modules = setOf(BackupModule.USER_CONTENT),
                preferences = { ByteArray(0) },
                inventory = { ByteArray(0) },
                diagnostics = { linkedMapOf("diagnostics.txt" to "counts only\n".toByteArray()) },
            )
            try {
                val hits = mutableListOf<String>()
                ZipInputStream(prepared.archive.inputStream().buffered()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val body = zip.readBytes()
                        if (String(body, Charsets.UTF_8).contains(sentinel)) {
                            hits += entry.name
                        }
                        zip.closeEntry()
                    }
                }
                assertEquals("导出包不得包含剪贴板/历史正文：$hits", emptyList<String>(), hits)
            } finally {
                runCatching { prepared.close() }
            }
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun diagnosticsPayloadIsNotEnrichedByTheExporter() {
        val base = java.nio.file.Files.createTempDirectory("diag-payload").toFile()
        try {
            val external = File(base, "external").apply { mkdirs() }
            val cache = File(base, "cache").apply { mkdirs() }
            val learning = "records=3\nretracted=1\npersistence=ok\nnativeApplied=2\nnativePending=0\n"
            val prepared = BackupExportPreparation.prepare(
                externalFiles = external,
                cache = cache,
                metadata = metadata,
                modules = setOf(BackupModule.USER_CONTENT),
                preferences = { ByteArray(0) },
                inventory = { ByteArray(0) },
                diagnostics = { linkedMapOf("learning.txt" to learning.toByteArray()) },
            )
            try {
                val payload = zipEntry(prepared.archive, "entries/diagnostics/learning.txt")
                assertEquals(
                    "诊断内容必须原样入包，不允许导出层追加用户正文",
                    learning,
                    payload.toString(Charsets.UTF_8),
                )
            } finally {
                runCatching { prepared.close() }
            }
        } finally {
            base.deleteRecursively()
        }
    }

    @Test fun noCrashSettingsOrExporterRemain() {
        val root = File(repoRoot(), "app/src/main/java/org/fcitx/fcitx5/android/ui/main")
        assertFalse(File(root, "settings/behavior/DiagnosticsExport.kt").exists())
        assertFalse(File(root, "settings/behavior/CrashRecordsFragment.kt").exists())
        assertFalse(File(root, "settings/SettingsRoute.kt").readText().contains("CrashRecords"))
    }

    private fun zipEntry(archive: File, name: String): ByteArray {
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == name) return zip.readBytes()
                zip.closeEntry()
            }
        }
        error("zip 缺少条目 $name")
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
