// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.backup

import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import org.fcitx.fcitx5.android.data.pinyin.dict.LibIMEDictionary
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class PersonalDictionaryMutationTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun enabledStateChangesOnlyAfterSuccessfulRename() {
        val file = temp.newFile("个人.dict").apply { writeText("synthetic") }
        val dictionary = LibIMEDictionary(file)
        dictionary.disable()
        assertFalse(dictionary.isEnabled)
        assertEquals("synthetic", dictionary.file.readText())
        dictionary.enable()
        assertTrue(dictionary.isEnabled)
        assertEquals(file, dictionary.file)
    }
    @Test fun destinationCollisionDoesNotOverwriteOrMisreportEnabledState() {
        val file = temp.newFile("same.dict").apply { writeText("original") }
        val collision = File(file.parentFile, "same.dict.disable").apply { writeText("other") }
        val dictionary = LibIMEDictionary(file)
        try { dictionary.disable(); fail("must reject") } catch (_: IOException) { }
        assertTrue(dictionary.isEnabled)
        assertEquals(file, dictionary.file)
        assertEquals("original", file.readText())
        assertEquals("other", collision.readText())
    }
    @Test fun actualDictionaryMutationIsRejectedWhileRestoreOwnsTheGate() {
        val file = temp.newFile("paused.dict").apply { writeText("original") }
        val dictionary = LibIMEDictionary(file)
        val lease = PersonalRestoreWriteGate.APP.reserveRestore().awaitQuiescent(5000)
        try {
            try { dictionary.disable(); fail("must reject") } catch (_: IOException) { }
            assertTrue(dictionary.isEnabled)
            assertEquals("original", file.readText())
        } finally { lease.releaseAfterVerification() }
        dictionary.disable()
        assertFalse(dictionary.isEnabled)
    }
}
