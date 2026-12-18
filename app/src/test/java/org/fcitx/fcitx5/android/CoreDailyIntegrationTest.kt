// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android

import java.io.File
import java.nio.file.Files
import org.fcitx.fcitx5.android.data.pinyin.DailyDictionaryIntegration
import org.junit.Assert.*
import org.junit.Test

class CoreDailyIntegrationTest {
    private val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
    private fun words() = File(assets, "dictionaries/core-daily-phrases.txt").reader().use {
        DailyDictionaryIntegration.phrases(it)
    }

    @Test fun migrationNeverTouchesEditedOrPrivateDictionaries() {
        // M-75 起日常词条已并入 bundled-all.dict，原 daily-cn.dict 资产被移除；
        // 这里验证安全契约：内容不是已发布版本（哈希不匹配）时一律不删。
        val directory = Files.createTempDirectory("daily-core-migration-").toFile()
        try {
            val on = File(directory, "daily-cn.dict").apply { writeText("edited daily words") }
            val off = File(directory, "daily-cn.dict.disable").apply { writeText("user disabled copy") }
            val private = File(directory, "my-words.dict").apply { writeText("personal") }
            DailyDictionaryIntegration.retirePublishedCopies(directory)
            assertEquals("edited daily words", on.readText())
            assertEquals("user disabled copy", off.readText())
            assertEquals("personal", private.readText())
        } finally { directory.deleteRecursively() }
    }
}
