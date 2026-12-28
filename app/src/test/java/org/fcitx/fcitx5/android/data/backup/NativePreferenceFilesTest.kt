// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativePreferenceFilesTest {
    @get:Rule val files = TemporaryFolder()
    private val native = NativePreferenceFiles

    @Test fun onlyPortableFieldsPassAndLocalKeyboardModesSurvive() {
        val merged = requireNotNull(native.filtered("pinyin.conf",
            "Prediction=True\nCloudPinyinEnabled=True\nShuangpinProfile=Ziranma\nPredictionSize=9999\n[Fuzzy]\nAN_ANG=True\n",
            "Prediction=False\nShuangpinProfile=Xiaohe\n[Fuzzy]\nAN_ANG=False\n"))
        assertTrue("Prediction=True" in merged && "ShuangpinProfile=Xiaohe" in merged && "AN_ANG=False" in merged)
        assertFalse("Prediction=False" in merged || "CloudPinyin" in merged || "9999" in merged)
        assertNull(native.filtered("profile", "[Groups/0]\nDefaultIM=unknown\n"))
        assertNull(native.filtered("table.conf", "File=../other\nCommand=run\nLibrary=plugin\n"))
        assertNull(native.filtered("chttrans.conf", "OpenCCS2TProfile=/tmp/script.json\n"))
        assertNull(native.filtered("punctuation.conf", "Enabled=False\nEnabled=True\n"))
        assertEquals("[Behavior]\nDefaultPageSize=6\n", native.filtered("config",
            "[Behavior]\nDefaultPageSize=6\nAllowInputMethodForPassword=True\n[Addons]\nEnabledAddons=bad\n"))
    }

    @Test fun punctuationAndConfigRoundTripThroughJournalAndPreserveLocalProfile() {
        val source = files.newFolder().canonicalFile
        val live = files.newFolder().canonicalFile
        val cache = files.newFolder().canonicalFile
        val saved = files.newFolder().canonicalFile
        val staging = files.newFolder().canonicalFile
        fun write(dir: File, name: String, text: String) {
            val target = File(dir, name)
            target.parentFile.mkdirs()
            target.writeText(text)
        }
        for (name in native.maps) write(source, "data/punctuation/$name", ". 。\n\" “ ”\n# ＃\n# #\n")
        write(source, "config/conf/chttrans.conf", "Engine=OpenCC\nOpenCCS2TProfile=s2tw.json\n")
        write(source, "config/conf/punctuation.conf", "Enabled=True\nIgnored=secret\n")
        write(source, "config/conf/table.conf", "Prediction=True\nFile=external\n")
        write(source, "config/config", "[Behavior]\nDefaultPageSize=6\n")
        write(source, "config/profile", "[Groups/0]\nDefaultIM=unused\n")
        write(live, "config/profile", "local")
        write(live, "config/conf/punctuation.conf", "Enabled=False\nLocalOnly=keep\n")
        val owned = mutableListOf<File>()
        BackupExportPreparation.prepare(source, cache, BackupMetadata("seesea.ime", "0.80", 1732, 42),
            setOf(BackupModule.SETTINGS), { "{}".toByteArray() }, { error("unused") }).use { archive ->
            BackupImportPreparation.prepare(archive.archive.inputStream(), cache, "seesea.ime").use { session ->
                val checked = session.reinspect()
                assertTrue(native.available(checked))
                val incoming = native.stage(checked, live, staging, owned)
                assertEquals(7, incoming.size)
                val restored = PersonalFileRestore.restore(incoming, live, saved, staging, {}, {})
                assertEquals(7, restored.files)
                assertEquals("local", File(live, "config/profile").readText())
                assertEquals("Enabled=True\nLocalOnly=keep\n", File(live, "config/conf/punctuation.conf").readText())
                assertEquals("Prediction=True\n", File(live, "config/conf/table.conf").readText())
                for (name in native.maps) assertEquals(". 。\n\" “ ”\n# ＃\n# #\n",
                    File(live, "data/punctuation/$name").readText())
            }
        }
    }

    @Test fun journalRejectsPluginAndTraversalTargets() {
        for (path in listOf("punc.mb.zh_CN/../bad", "punc.mb.en", "secret"))
            assertThrows(IllegalArgumentException::class.java) { BackupRestoreJournal.validatePath("punctuation", path) }
        assertThrows(IllegalArgumentException::class.java) { BackupRestoreJournal.validatePath("native-conf", "plugin.conf") }
    }
}
