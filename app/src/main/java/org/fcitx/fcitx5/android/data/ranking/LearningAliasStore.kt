// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * G1 storage-side aliases for cross-layout learning.
 *
 * `usage.tsv` cannot express "these two codes mean the same word", so a small sidecar
 * holds it. A later B3 change can read [load] when ranking candidates for either pool.
 */
object LearningAliasStore {
    private const val FILE = "aliases.tsv"

    fun file(context: Context): File = File(File(context.filesDir, "user-ranking"), FILE)

    fun load(context: Context): List<LearningRecords.Alias> = runCatching {
        val file = file(context)
        if (!file.isFile || file.length() > 2L * 1024 * 1024) emptyList()
        else LearningRecords.parseAliases(file.readText(Charsets.UTF_8))
    }.getOrDefault(emptyList())

    suspend fun save(context: Context, aliases: List<LearningRecords.Alias>): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = file(context)
                file.parentFile?.mkdirs()
                val text = buildString {
                    appendLine("word\talphabetCodes\tnineKeyCodes\tcount")
                    aliases.forEach { alias ->
                        append(alias.word.replace('\t', ' ')).append('\t')
                        append(alias.alphabetCodes.joinToString(",")).append('\t')
                        append(alias.nineKeyCodes.joinToString(",")).append('\t')
                        append(alias.count).append('\n')
                    }
                }
                file.writeText(text, Charsets.UTF_8)
            }.isSuccess
        }

    fun refresh(context: Context): Int {
        val aliases = LearningRecords.aliases(UserCandidateRanker.get(context).entries())
        runCatching {
            val file = file(context)
            file.parentFile?.mkdirs()
            file.writeText(
                buildString {
                    appendLine("word\talphabetCodes\tnineKeyCodes\tcount")
                    aliases.forEach {
                        append(it.word.replace('\t', ' ')).append('\t')
                        append(it.alphabetCodes.joinToString(",")).append('\t')
                        append(it.nineKeyCodes.joinToString(",")).append('\t')
                        append(it.count).append('\n')
                    }
                },
                Charsets.UTF_8
            )
        }
        return aliases.size
    }
}
