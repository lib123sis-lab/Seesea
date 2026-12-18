package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.core.DefaultFuzzyPinyin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DefaultFuzzyPinyinTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun firstRunCreatesFuzzySettings() {
        val external = temporary.newFolder("fresh")
        DefaultFuzzyPinyin.seedIfMissing(external)
        val config = File(external, "config/conf/pinyin.conf")
        assertTrue(config.isFile)
        assertTrue(config.readText().contains("[Fuzzy]"))
        assertTrue(config.readText().contains("AN_ANG=True"))
        assertTrue(config.readText().contains("Z_ZH=True"))
        assertTrue(config.readText().contains("L_N=True"))
        assertTrue(config.readText().contains("UAN_UANG=True"))
        assertTrue(config.readText().contains("IAN_IANG=True"))
    }

    @Test fun updateDoesNotOverwriteExistingUserChoices() {
        val external = temporary.newFolder("existing")
        val config = File(external, "config/conf/pinyin.conf")
        assertTrue(config.parentFile!!.mkdirs())
        val saved = "[Fuzzy]\\nAN_ANG=False\\nS_SH=False\\n"
        config.writeText(saved)
        DefaultFuzzyPinyin.seedIfMissing(external)
        assertEquals(saved, config.readText())
    }
}
