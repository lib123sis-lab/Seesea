// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

class BackupChainTest {
    @get:Rule val temp = TemporaryFolder()
    private val pkg = "seesea.ime"
    private val files = mutableMapOf<String, File>()
    private val base = "20261221-101010"

    private fun snapshot(previous: BackupPrevious?, vararg rows: Pair<String, String>): BackupPrevious {
        val sources = rows.map { (name, value) ->
            BackupSource(BackupRoot.PINYIN_USER, name, temp.newFile().apply { writeText(value) })
        }
        val file = temp.newFile()
        val stamp = if (previous == null) base else "2026122${files.size + 1}-101010-d${files.size}-$base"
        val manifest = BackupArchive.write(file.outputStream(), BackupMetadata(pkg, "test", 1652, 1000),
            setOf(BackupModule.USER_CONTENT), sources, previous = previous)
        val (length, hash) = BackupArchive.hash(file, file.length())
        files[hash] = file
        return BackupPrevious(BackupParent("fcitx5-auto-$stamp.zip", hash, length), manifest)
    }

    private fun restore(head: BackupPrevious) = BackupImportPreparation.prepare(
        files.getValue(head.parent.sha256).inputStream(), temp.newFolder(), pkg,
        lookup = { files[it.sha256]?.inputStream() }
    )

    @Test fun onlyChangedEntriesWrittenAndDeletionsSurviveTwoDeltas() {
        val stable = "customphrase" to "same"
        val first = snapshot(null, stable, "user.dict" to "old")
        val second = snapshot(first, stable, "user.dict" to "new", "user.history" to "added")
        val third = snapshot(second, stable, "user.dict" to "new")
        ZipFile(files.getValue(third.parent.sha256)).use { zip ->
            assertEquals(setOf("manifest.json", "delta.json"), zip.entries().asSequence().map { it.name }.toSet())
        }
        restore(second).use { assertEquals(setOf("same", "new", "added"), it.reinspect().files.values.map { file -> file.readText() }.toSet()) }
        restore(third).use { assertEquals(setOf("same", "new"), it.reinspect().files.values.map { file -> file.readText() }.toSet()) }
        restore(first).use { assertEquals(2, it.reinspect().files.size) }
    }

    @Test fun missingOrSubstitutedParentCannotProduceRestorePreview() {
        val first = snapshot(null, "customphrase" to "same")
        val second = snapshot(first, "customphrase" to "same")
        val file = files.remove(first.parent.sha256)!!
        for (replacement in listOf(null, file)) {
            replacement?.let {
                it.writeBytes(ByteArray(it.length().toInt()))
                files[first.parent.sha256] = it
            }
            val error = runCatching { restore(second).close() }.exceptionOrNull()
            assertTrue(error is BackupChain.Missing)
        }
    }

    @Test fun retentionDropsWholeGenerationNewestDeltaFirstAndIgnoresUserZip() {
        val removed = mutableListOf<String>()
        fun item(name: String, time: Long) = BackupChain.Stored(name, time, 10) { removed.add(name) }
        val initial = "fcitx5-auto-$base.zip"
        val delta = "fcitx5-auto-20261222-101010-d1-$base.zip"
        val items = listOf(item(initial, 1), item(delta, 3), item("personal.zip", 1))
        BackupChain.prune(items, 2, 5, 100)
        assertTrue(removed.isEmpty())
        BackupChain.prune(items + item("fcitx5-auto-20261223-101010.zip", 4), 2, 5, 100)
        assertEquals(listOf(delta, initial), removed)
    }
}
