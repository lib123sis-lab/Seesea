// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.storage

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LegacyHandwritingCleanupTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun retiresKnownCopiesOnlyAndCanBeRepeated() {
        val files = temp.newFolder("files")
        val cache = temp.newFolder("cache")
        val original = File("src/main/assets/handwriting/characters.txt")
        val dirs = listOf("handwriting-models", "handwriting-hi").flatMap {
            listOf(File(files, it), File(cache, "handwriting-models.tmp-$it"))
        }
        dirs.forEach { original.copyTo(File(it, original.name)) }
        val custom = File(dirs.first(), "personal.txt").apply { writeText("retain") }
        val unknown = File(cache, "handwriting-models.zip").apply { writeText("other") }
        val modified = File(dirs.last(), original.name)
        modified.writeBytes(original.readBytes().apply { this[0] = (this[0]+1).toByte() })
        repeat(2) { LegacyHandwritingCleanup.run(files, cache) }
        assertTrue(custom.exists() && unknown.exists() && modified.exists())
        assertFalse(File(dirs.first(),original.name).exists())
        assertFalse(dirs[1].exists())
        assertFalse(dirs[2].exists())
    }

    @Test fun historicalPacksRequireKnownLocationAndContent() {
        val files = temp.newFolder("files")
        val cache = temp.newFolder("cache")
        val privateDir = temp.newFolder("noBackup")
        val valid = File(files, "voice-model-cn-v1.old/ivector/online_cmvn.conf")
        valid.parentFile!!.mkdirs()
        valid.createNewFile()
        val changed = File(files, "voice-model-cn-v1.stage/ivector/online_cmvn.conf")
        changed.parentFile!!.mkdirs()
        changed.writeText("personal")
        val unknown = File(privateDir, "hy-staging.part").apply { writeText("unknown") }
        val live = File(files, "voice/ivector/online_cmvn.conf")
        live.parentFile!!.mkdirs()
        live.createNewFile()
        val protected = listOf(
            File(files, "voice/cn-sherpa.backup/tokens.txt"),
            File(files, "voice/bilingual-sherpa/tokens.txt"),
            File(cache, "voice-model-download-en/encoder.int8.onnx")
        ).onEach { it.parentFile!!.mkdirs(); it.writeText("custom") }
        repeat(2) { RetiredModelFiles.run(files, cache, privateDir) }
        assertTrue(protected.all { it.readText() == "custom" })
        assertFalse(valid.exists())
        assertTrue(changed.exists() && unknown.exists() && live.exists())
    }

    @Test fun symlinkDoesNotRedirectCleanup() {
        val files = temp.newFolder("files")
        val cache = temp.newFolder("cache")
        val external = temp.newFolder("unrelated")
        val outside = File("src/main/assets/handwriting/characters.txt").copyTo(File(external,"characters.txt"))
        try {
            java.nio.file.Files.createSymbolicLink(File(files, "handwriting-hi").toPath(), external.toPath())
        } catch (e: java.nio.file.FileSystemException) {
            if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) throw e
            org.junit.Assume.assumeNoException("Windows symlink privilege unavailable", e)
        }
        LegacyHandwritingCleanup.run(files, cache)
        assertTrue(outside.exists())
    }
}
