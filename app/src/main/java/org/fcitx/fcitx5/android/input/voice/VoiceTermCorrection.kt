// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import org.fcitx.fcitx5.android.data.pinyin.PinyinDictManager
import org.fcitx.fcitx5.android.data.pinyin.HandwritingPinyin
import timber.log.Timber
import java.text.Normalizer

/**
 * Built-in correction step for dictation results.
 *
 * Accept only a term of the same length and pronunciation.
 *
 * Terms travel with the downloadable voice packs (`assets/voice/rules/<pack>.tsv`): a pack only
 * contributes its terms while it is installed, and installing several packs merges their terms.
 * The merge is de-duplicated by term text and by pinyin, so the same word is never corrected
 * twice and a pinyin collides at most once (the longer term wins). Personal vocabulary is always
 * merged on top of the installed packs.
 */
internal object VoiceTermCorrection {

    data class Result(val text: String, val substitutions: Int)

    private const val MAX_TERM = 8
    private const val MIN_TERM = 3
    private const val RULE_DIR = "voice/rules"

    @Volatile private var index: Map<String, String>? = null
    @Volatile private var indexKey: String = ""

    fun apply(context: Context, text: String): Result {
        if (text.length < MIN_TERM || text.length > 240) return Result(text, 0)
        val entries = index(context) ?: return Result(text, 0)
        if (entries.isEmpty()) return Result(text, 0)
        val out = StringBuilder(text.length)
        var i = 0
        var changed = 0
        while (i < text.length) {
            var matched = 0
            if (text[i] in '\u4e00'..'\u9fff') {
                val max = minOf(MAX_TERM, text.length - i)
                for (len in max downTo MIN_TERM) {
                    val end = i + len
                    if (text.subSequence(i, end).any { it !in '\u4e00'..'\u9fff' }) continue
                    val word = text.substring(i, end)
                    val replacement = entries[readingKey(word)] ?: continue
                    if (replacement == word) continue
                    out.append(replacement)
                    matched = len
                    changed++
                    break
                }
            }
            if (matched == 0) {
                out.append(text[i])
                i++
            } else {
                i += matched
            }
        }
        return Result(out.toString(), changed)
    }

    /** Drop the cached table; used when packs or personal vocabulary change. */
    fun invalidate() {
        index = null
        indexKey = ""
    }

    private fun index(context: Context): Map<String, String> {
        val packs = ArrayList<String>(2)
        if (installed(context, SherpaVoiceModels.CHINESE)) packs += "cn"
        if (installed(context, SherpaVoiceModels.CHINESE_HQ)) packs += "cn-hq"
        val vocabulary = runCatching { PinyinDictManager.voiceVocabularyForCorrection() }
            .onFailure { Timber.w(it, "term correction: vocabulary unavailable") }
            .getOrDefault(emptyList())
        val key = packs.joinToString(",") + "|" + vocabulary.size
        index?.let { if (indexKey == key) return it }

        val byReading = HashMap<String, String>(4096)
        val terms = HashSet<String>(4096)
        fun offer(term: String, reading: String) {
            if (term.length !in MIN_TERM..MAX_TERM) return
            if (term.any { it !in '\u4e00'..'\u9fff' }) return
            if (reading.isEmpty() || reading.length < term.length) return
            if (!terms.add(term)) return
            val existing = byReading[reading]
            if (existing == null || existing.length < term.length) byReading[reading] = term
        }
        // Installed packs first: the high-accuracy pack is listed ahead of the base pack, so on a
        // pinyin collision the longer / more specific term wins regardless of install order.
        for (pack in packs) {
            runCatching {
                context.assets.open("$RULE_DIR/$pack.tsv").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        if (line.isBlank() || line.startsWith("#")) continue
                        val tab = line.indexOf('\t')
                        if (tab <= 0) continue
                        offer(line.substring(tab + 1).trim(), line.substring(0, tab).trim())
                    }
                }
            }.onFailure { Timber.w(it, "term correction: rules for %s unavailable", pack) }
        }
        for (word in vocabulary) {
            offer(word, readingKey(word))
        }
        val built = byReading
        index = built
        indexKey = key
        return built
    }

    private fun installed(context: Context, language: String): Boolean =
        runCatching { SherpaVoiceModels.isAvailable(context, language) }.getOrDefault(false)

    private fun readingKey(word: String): String {
        val map = HandwritingPinyin.readingMap()
        val key = StringBuilder(word.length * 3)
        for (ch in word) {
            val reading = map[ch] ?: return ""
            key.append(plainLetters(reading))
        }
        return key.toString()
    }

    private fun plainLetters(reading: String): String {
        val decomposed = Normalizer.normalize(reading, Normalizer.Form.NFD)
        val out = StringBuilder(reading.length)
        for (ch in decomposed) {
            if (ch in 'a'..'z') out.append(ch)
            else if (ch in 'A'..'Z') out.append(ch.lowercaseChar())
        }
        return out.toString()
    }
}
