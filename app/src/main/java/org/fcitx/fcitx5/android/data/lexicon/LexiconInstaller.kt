// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import timber.log.Timber

/** Called on the native startup thread before custom phrases are loaded. */
object LexiconInstaller {
    fun install(context: Context, externalRoot: File) {
        runCatching {
            val root = File(externalRoot, "data/pinyin")
            check(root.exists() || root.mkdirs()) { "Cannot create phrase directory" }
            val marker = File(root, "lexicon-v043.done")
            if (!marker.exists()) migrateV043(context, root, marker)
            seedSystemPhrases(root)
        }.onFailure { Timber.w(it, "Lexicon migration deferred; user phrases preserved") }
    }

    /** Retires the proven 0.4.2 everyday phrase block once; user keys are preserved. */
    private fun migrateV043(context: Context, root: File, marker: File) {
        runCatching {
            val target = File(root, "customphrase")
            val existing = if (target.exists()) target.readText() else ""
            val legacy = context.assets.open("lexicon/legacy-v042-defaults.txt").bufferedReader().use { it.readText() }
            val result = LexiconMigrationPlan.migrate(existing, legacy)
            if (existing != result.text) {
                if (target.exists()) {
                    val backup = File(root, "customphrase.before-v043")
                    if (!backup.exists()) writeAtomic(backup, existing)
                }
                writeAtomic(target, result.text)
            }
            val manifest = context.assets.open("lexicon/manifest-v043.json").bufferedReader().use { it.readText() }
            writeAtomic(File(root, "lexicon-system-version.json"), manifest)
            writeAtomic(marker, "v043\n")
            Timber.i("Lexicon v043: retired %d proven system defaults; user history untouched", result.removedLegacy)
        }.onFailure { Timber.w(it, "Lexicon v043 deferred; user phrases preserved") }
    }

    /** Adds system defaults shipped after v043 to the file the engine actually loads. */
    private fun seedSystemPhrases(root: File) {
        val marker = File(root, "lexicon-${SystemPhraseDefaults.VERSION}.done")
        if (marker.exists()) return
        val target = File(root, "customphrase")
        val existing = if (target.exists()) target.readText() else ""
        val injected = SystemPhraseDefaults.inject(existing, SystemPhraseDefaults.Builtin)
        val result = SystemPhraseDefaults.retune(
            injected, SystemPhraseDefaults.Retired, SystemPhraseDefaults.Builtin
        )
        if (result != existing) writeAtomic(target, result)
        writeAtomic(marker, SystemPhraseDefaults.VERSION + "\n")
        Timber.i("Lexicon %s: system phrase defaults injected", SystemPhraseDefaults.VERSION)
    }

    private fun writeAtomic(file: File, text: String) {
        val atomic = AtomicFile(file)
        var output: FileOutputStream? = null
        try { output = atomic.startWrite(); output.write(text.toByteArray(Charsets.UTF_8)); atomic.finishWrite(output) }
        catch (failure: Throwable) { output?.let { atomic.failWrite(it) }; throw failure }
    }
}
