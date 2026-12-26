/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 备份「导出 → 导入」端到端（内存 zip，纯 JVM）。
 *
 * 不经过 Android：用户内容用 `inputTelemetry`（events.tsv）与 `preferences`（values.json）
 * 作为最小样本，断言导入后字节一致、清单一致，以及导入端拒绝清单外文件以及未按清单存放的文件。
 */
class BackupRoundTripTest {

    private val metadata = BackupMetadata(
        applicationId = "org.fcitx.fcitx5.android",
        versionName = "0.5.8",
        versionCode = 50800L,
        exportedAt = 1_700_000_000_123L,
    )

    private val preferenceBytes = """{"nine_key_dp_sentences":true,"theme":"material"}"""
        .toByteArray(Charsets.UTF_8)
    private val telemetryBytes = "word\tcount\n你好\t3\n候选\t2\n".toByteArray(Charsets.UTF_8)

    @Test
    fun exportThenImportPreservesUserContentBytes() = withTempDirs { external, cache ->
        val prepared = export(external, cache)
        val archive = prepared.archive.readBytes()
        try {
            val imported = BackupImportPreparation.prepare(
                archive.inputStream(),
                cache,
                metadata.applicationId,
            )
            try {
                val inspected = imported.inspected
                assertEquals(prepared.manifest, inspected.manifest)
                assertEquals(
                    "导入必须解出清单里的每个文件",
                    prepared.manifest.entries.size,
                    inspected.files.size,
                )
                assertEquals(
                    preferenceBytes.toList(),
                    inspected.files.getValue("entries/preferences/values.json").readBytes().toList(),
                )
                assertEquals(
                    telemetryBytes.toList(),
                    inspected.files.getValue("entries/input-telemetry/events.tsv").readBytes().toList(),
                )
                assertEquals(
                    "重新校验应拿到同一份清单",
                    inspected.manifest,
                    imported.reinspect().manifest,
                )
            } finally {
                imported.close()
            }
        } finally {
            prepared.close()
        }
    }

    @Test
    fun importRejectsPayloadThatIsNotInTheManifest() = withTempDirs { external, cache ->
        val prepared = export(external, cache)
        val archive = prepared.archive.readBytes()
        try {
            val tampered = rewriteZip(archive) { entries ->
                entries.put(
                    "entries/diagnostics/not-in-manifest.txt",
                    "surprise".toByteArray(),
                )
            }
            val thrown = assertThrows(IllegalArgumentException::class.java) {
                BackupImportPreparation.prepare(
                    tampered.inputStream(),
                    cache,
                    metadata.applicationId,
                ).close()
            }
            assertTrue(
                "应拒绝清单外文件，实际：${thrown.message}",
                thrown.message.orEmpty().contains("清单外文件"),
            )
        } finally {
            prepared.close()
        }
    }

    @Test
    fun importRejectsRenamedRootWhenPayloadDoesNotMatchManifest() = withTempDirs { external, cache ->
        val prepared = export(external, cache)
        val archive = prepared.archive.readBytes()
        try {
            val tampered = rewriteZip(archive) { entries ->
                val manifest = entries.getValue("manifest.json")
                    .toString(Charsets.UTF_8)
                    .replace("\"input-telemetry\"", "\"input-telemetry-unknown\"")
                entries.put("manifest.json", manifest.toByteArray(Charsets.UTF_8))
            }
            assertThrows(RuntimeException::class.java) {
                BackupImportPreparation.prepare(
                    tampered.inputStream(),
                    cache,
                    metadata.applicationId,
                ).close()
            }
        } finally {
            prepared.close()
        }
    }

    @Test
    fun roundTripKeepsModulesAndHashesStable() = withTempDirs { external, cache ->
        val prepared = export(external, cache)
        try {
            val roots = prepared.manifest.entries.map { it.root }.toSet()
            assertEquals(
                setOf(BackupRoot.PREFERENCES, BackupRoot.INPUT_TELEMETRY),
                roots,
            )
            assertTrue(
                "清单必须带稳定的 sha256",
                prepared.manifest.entries.all { it.sha256.matches(Regex("[a-f0-9]{64}")) },
            )
            assertEquals(
                setOf(BackupModule.USER_CONTENT, BackupModule.SETTINGS),
                prepared.manifest.modules.toSet(),
            )
            assertEquals(1, prepared.manifest.schemaVersion)
        } finally {
            prepared.close()
        }
    }

    @Test
    fun retiredContentIsVerifiedButNotExposedToRestore() = withTempDirs { external, cache ->
        val archive = export(external, cache).use { it.archive.readBytes() }
        for ((root, name) in listOf("retired-settings" to "old.bin", "preferences" to "obsolete.json")) {
            val key = "entries/$root/$name"
            val mixed = rewriteZip(archive) { files ->
                files[key] = files.remove("entries/input-telemetry/events.tsv")!!
                val manifest = files.getValue("manifest.json").toString(Charsets.UTF_8)
                    .replace("\"input-telemetry\"", "\"$root\"").replace("\"events.tsv\"", "\"$name\"")
                    .replaceFirst("{", """{"obsoleteField":true,""")
                files["manifest.json"] = manifest.toByteArray()
            }
            BackupImportPreparation.prepare(mixed.inputStream(), cache, metadata.applicationId).use {
                val verified = it.reinspect()
                assertEquals(setOf("entries/preferences/values.json"), verified.files.keys)
                assertEquals(BackupRoot.PREFERENCES, verified.manifest.entries.single().root)
                assertEquals(preferenceBytes.toList(), verified.files.values.single().readBytes().toList())
            }
            val damaged = rewriteZip(mixed) { it[key] = byteArrayOf(0) }
            assertThrows(IllegalArgumentException::class.java) {
                BackupImportPreparation.prepare(damaged.inputStream(), cache, metadata.applicationId).close()
            }
        }
    }

    @Test
    fun obsoleteLegacyValuesDoNotBlockSupportedKeys() {
        val xml = """<map><string name="theme">night</string>
            <long name="handwriting-pause-ms" value="1800"/>
            <obsolete name="retired" option="test">v1</obsolete>
            <int name="size" value="bad"/></map>"""
        assertEquals(mapOf("theme" to "night"), LegacyBackupPreferences.decode(xml.toByteArray(), setOf("theme", "size")))
    }

    @Test
    fun incrementalZipChecksRetiredFilesBeforeDiscardingThem() = withTempDirs { external, cache ->
        val settings = File(external, "settings").apply { writeBytes(preferenceBytes) }
        val retired = File(external, "retired").apply { writeText("old") }
        val files = listOf(BackupSource(BackupRoot.PREFERENCES, "values.json", settings),
            BackupSource(BackupRoot.CONFIG, "obsolete.conf", retired))
        val base = java.io.ByteArrayOutputStream()
        val modules = setOf(BackupModule.SETTINGS)
        val original = BackupArchive.write(base, metadata, modules, files)
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(base.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val parent = BackupParent("fcitx5-auto-20261225-150000.zip", hash, base.size().toLong())
        val delta = java.io.ByteArrayOutputStream()
        BackupArchive.write(delta, metadata, modules, files, previous = BackupPrevious(parent, original))
        BackupImportPreparation.prepare(delta.toByteArray().inputStream(), cache, metadata.applicationId,
            lookup = { base.toByteArray().inputStream() }).use {
            assertEquals(setOf("entries/preferences/values.json"), it.reinspect().files.keys)
        }
    }

    // ---- helpers --------------------------------------------------------

    @Test
    fun nativeWriteChecksPreserveTheCurrentBinaryHistoryFormatOnly() {
        val before = "f1f0263bd80779595adb611092918b6810d87dc69356f638b8d2eb6067daef26"
        val after = "05c559bdbd5cbc2285834d179e5a728a76aa0f7db2a48077dfbc6e85cb4f639c"
        NativeBackupFingerprint.requireCompatible(before, after)
        NativeBackupFingerprint.requireCompatible(after, after)
        assertThrows(java.io.IOException::class.java) {
            NativeBackupFingerprint.requireCompatible("0".repeat(64), after)
        }
    }

    private fun export(external: File, cache: File): BackupExportPreparation.Prepared {
        File(external, "data/pinyin").mkdirs()
        return BackupExportPreparation.prepare(
            externalFiles = external,
            cache = cache,
            metadata = metadata,
            modules = setOf(BackupModule.USER_CONTENT, BackupModule.SETTINGS),
            preferences = { preferenceBytes },
            inventory = { ByteArray(0) },
            inputTelemetry = { telemetryBytes },
        )
    }

    /** 复制一个 zip，并允许调用方增删/替换条目（按条目名排序写回，manifest 仍在最后）。 */
    private fun rewriteZip(
        archive: ByteArray,
        mutate: (LinkedHashMap<String, ByteArray>) -> Unit,
    ): ByteArray {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(archive.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }
        mutate(entries)
        val out = java.io.ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun withTempDirs(block: (external: File, cache: File) -> Unit) {
        val base = java.nio.file.Files.createTempDirectory("backup-roundtrip").toFile()
        try {
            val external = File(base, "external").apply { mkdirs() }
            val cache = File(base, "cache").apply { mkdirs() }
            block(external, cache)
        } finally {
            base.deleteRecursively()
        }
    }
}
