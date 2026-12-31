// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.core

import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class NativeCorrectionStampTest {
    @get:Rule val folder = TemporaryFolder()
    @Test fun unchangedConfigurationCanReuseOnlyItsOwnVerifiedState() {
        val config = folder.newFile()
        val opts = mapOf("typo_near" to true, "native_pairs" to 21, "native_Correction" to "None")
        config.writeText("[Fuzzy]\nAN_ANG=True\n")
        val first = NativeCorrectionStamp.compute(config, opts, 1762)
        assertNotNull(first)
        assertEquals(first, NativeCorrectionStamp.compute(config, opts.toList().reversed().toMap(), 1762))
        assertEquals(first, NativeCorrectionStamp.compute(config, opts + ("unrelated" to false), 1762))
        for (different in listOf(opts + ("typo_near" to false),opts + ("native_pairs" to 12),
                opts + ("native_Correction" to "Qwerty"), opts + ("typo_pairs" to 23))) {
            assertNotEquals(first, NativeCorrectionStamp.compute(config,different,1762))
        }
        assertNotEquals(first, NativeCorrectionStamp.compute(config,opts,1772))
        val t = config.lastModified()
        config.writeText("[Fuzzy]\nEN_ENG=True\n")
        config.setLastModified(t)
        assertNotEquals(first, NativeCorrectionStamp.compute(config,opts,1762))
        assertNull(NativeCorrectionStamp.compute(config, emptyMap<String, Any>(),1762))
        assertNull(NativeCorrectionStamp.compute(File(folder.root,"missing"),opts,1762))
        config.writeBytes(ByteArray(1024*1024))
        assertNull(NativeCorrectionStamp.compute(config,opts,1762))
    }
}
