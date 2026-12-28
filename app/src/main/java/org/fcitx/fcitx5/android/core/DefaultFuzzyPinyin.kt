// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.core

import timber.log.Timber
import java.io.File

/**
 * Supply the native opt-in baseline for a missing file. CorrectionPolicy captures
 * it once and applies the actual switches before the engine publishes ON_READY.
 * Seeding zeros here would permanently empty the automatic mode on first opt-in.
 *
 * Android native-lib.cpp sets FCITX_CONFIG_HOME to <externalFiles>/config;
 * the Pinyin addon reads the package's conf/pinyin.conf under that directory.
 * Never rewrite an existing configuration: existing user-selected fuzzy and
 * candidate preferences must survive application updates.
 *
 * Called on the Fcitx startup thread before startupFcitx reads its configuration.
 */
internal object DefaultFuzzyPinyin {
    private val defaults = """
        [Fuzzy]
        VE_UE=True
        NG_GN=True
        Inner=True
        InnerShort=True
        PartialFinal=True
        AN_ANG=True
        EN_ENG=True
        IN_ING=True
        Z_ZH=True
        C_CH=True
        S_SH=True
        L_N=True
        UAN_UANG=True
        IAN_IANG=True
    """.trimIndent() + "\n"

    fun seedIfMissing(externalFiles: File) {
        val path = File(externalFiles, "config/conf/pinyin.conf")
        if (path.exists()) return
        val directory = path.parentFile ?: return
        try {
            if (!directory.isDirectory && !directory.mkdirs()) return
            val temporary = File.createTempFile("pinyin-fuzzy-default-", ".tmp", directory)
            try {
                temporary.writeText(defaults, Charsets.UTF_8)
                if (!path.exists() && !temporary.renameTo(path)) {
                    Timber.w("Could not install default fuzzy Pinyin config")
                }
            } finally {
                temporary.delete()
            }
        } catch (error: Exception) {
            // Failure must never prevent the keyboard from starting.
            Timber.w(error, "Default fuzzy Pinyin configuration was not written")
        }
    }
}
