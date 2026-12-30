// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.core.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PinyinAssetsTest {
    @get:Rule val temporary = TemporaryFolder()
    private val lm = "usr/share/libime/zh_CN.lm"
    private val dict = "usr/share/libime/sc.dict"
    private val bytes = ByteArray(140_003) { it.toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
    private val manifest = mapOf(lm to hash, dict to hash)
    private val published = mutableListOf<String>()
    private val assets = PinyinAssets { stage, file ->
        assertEquals(file.parentFile, stage.parentFile)
        Files.move(stage.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        published += file.name
    }

    private fun apk(): File = temporary.newFile("fixture.apk").also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            for (path in manifest.keys) {
                zip.putNextEntry(ZipEntry("assets/$path"))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    @Test fun interruptedInstallRepairsMissingOrCorruptNativeAddons() {
        val root = temporary.newFolder()
        val paths = listOf("addon/androidkeyboard", "addon/androidfrontend", "inputmethod/shuangpin")
            .map { "usr/share/fcitx5/$it.conf" }
        val descriptors = paths.associateWith { manifest.getValue(lm) }
        val apk = temporary.newFile("addons.apk")
        ZipOutputStream(apk.outputStream()).use { zip ->
            for (path in paths) {
                zip.putNextEntry(ZipEntry("assets/$path"))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        assets.ensure(root, apk, descriptors, descriptors)
        root.resolve(paths.first()).delete()
        root.resolve(paths[1]).writeBytes(ByteArray(bytes.size))
        published.clear()
        assets.ensure(root, apk, descriptors, descriptors)
        assertEquals(listOf("androidkeyboard.conf", "androidfrontend.conf"), published)
        for (path in paths) assertArrayEquals(bytes, root.resolve(path).readBytes())
    }

    @Test fun sameDescriptorStillRecoversTruncatedAndMissingFilesAndSkipsHealthyOnes() {
        val root = temporary.newFolder()
        val apk = apk()
        val model = root.resolve(lm)
        val dictionary = root.resolve(dict)
        val personal = root.resolve("data/pinyin/dictionaries/mine.dict")
        personal.parentFile!!.mkdirs()
        personal.writeText("preserve")
        assets.ensure(root, apk, emptyMap(), manifest)
        assertEquals(2, published.size)
        published.clear()
        model.writeBytes(bytes.copyOf(8192))
        assets.ensure(root, apk, manifest, manifest)
        assertEquals(listOf(model.name), published)
        assertArrayEquals(bytes, model.readBytes())
        published.clear()
        Files.delete(dictionary.toPath())
        assets.ensure(root, apk, manifest, manifest)
        assertEquals(listOf(dictionary.name), published)
        assertArrayEquals(bytes, dictionary.readBytes())
        published.clear()
        val stage = File(model.parentFile, ".zh_CN.lm.seesea-part")
        stage.writeText("interrupted")
        assets.ensure(root, apk, manifest, manifest)
        assertFalse(stage.exists())
        assertEquals(0, published.size)
        assertEquals("preserve", personal.readText())
    }

    @Test fun sameLengthUpgradeChecksHashBeforeReplacingPreviouslyWorkingResource() {
        val root = temporary.newFolder()
        val apk = apk()
        val model = root.resolve(lm)
        model.parentFile!!.mkdirs()
        val previous = bytes.reversedArray()
        model.writeBytes(previous)
        val old = mapOf(lm to "previous")
        assertThrows(IOException::class.java) { assets.ensure(root, apk, old, mapOf(lm to "wrong")) }
        assertArrayEquals(previous, model.readBytes())
        assertEquals(listOf(model.name), model.parentFile!!.list()!!.toList())
        assets.ensure(root, apk, old, manifest)
        assertArrayEquals(bytes, model.readBytes())
    }

    @Test fun interruptedWriteOrFailedRenameKeepsOldFileAndRemovesStage() {
        val file = temporary.newFile("descriptor.json")
        file.writeText("original")
        assertThrows(IOException::class.java) {
            assets.writeAtomically(file) {
                it.write(123)
                throw IOException("simulated disk full")
            }
        }
        assertEquals("original", file.readText())
        val failed = PinyinAssets { _, _ -> throw IOException("simulated rename failure") }
        assertThrows(IOException::class.java) { failed.writeAtomically(file) { it.write(bytes) } }
        assertEquals("original", file.readText())
        assertEquals(listOf(file.name), temporary.root.list()!!.toList())
    }
}
