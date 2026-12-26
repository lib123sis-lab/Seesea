// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.dict

import org.fcitx.fcitx5.android.data.pinyin.dict.PinyinDictionary
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class DictionaryOutputTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun preserveOriginalOnConversionFailureOrOutOfSpace() {
        val source = folder.newFile("old.scel").apply { writeText("source") }
        val destination = folder.newFile("current.dict").apply { writeText("keep") }
        assertThrows(IOException::class.java) {
            DictionaryOutput.write(source, destination, "dict") {
                it.writeText("partial")
                throw IOException("No space left on device")
            }
        }
        assertThrows(IllegalStateException::class.java) {
            DictionaryOutput.write(source, destination, "dict") { }
        }
        assertThrows(IllegalStateException::class.java) {
            DictionaryOutput.write(source, destination, "dict", false) { it.writeText("new") }
        }
        assertEquals("keep", destination.readText())
        assertEquals(2, folder.root.listFiles()!!.size)
    }

    @Test fun validatePathsAndReplaceOnlyAfterSuccess() {
        val source = folder.newFile("old.dict.disable").apply { writeText("original") }
        val destination = folder.newFile("new.dict").apply { writeText("current") }
        assertEquals(PinyinDictionary.Type.LibIME, PinyinDictionary.Type.fromFileName(source.name))
        assertEquals(PinyinDictionary.Type.Sougou, PinyinDictionary.Type.fromFileName("old.scel"))
        assertThrows(IllegalArgumentException::class.java) { DictionaryOutput.write(source, destination, "txt") {} }
        assertThrows(IllegalArgumentException::class.java) { DictionaryOutput.write(destination, destination, "dict") {} }
        DictionaryOutput.write(source, destination, "dict") {
            it.writeText(source.readText())
            assertEquals("current", destination.readText())
        }
        assertEquals("original", destination.readText())
        assertEquals(2, folder.root.listFiles()!!.size)
    }
}
