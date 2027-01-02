/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.lm.CharBigramScorer
import org.fcitx.fcitx5.android.input.candidates.sentence.PinyinLattice
import org.fcitx.fcitx5.android.input.candidates.sentence.SentenceCandidates
import org.fcitx.fcitx5.android.input.candidates.SingleSyllableChars
import org.fcitx.fcitx5.android.input.candidates.HotwordCandidates
import org.fcitx.fcitx5.android.input.candidates.RemainderCandidateFilter
import org.fcitx.fcitx5.android.input.candidates.CandidateSyllableText
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates
import org.fcitx.fcitx5.android.input.candidates.NineKeySyllables
import org.fcitx.fcitx5.android.input.candidates.sentence.NativeSentencePresentation
import org.fcitx.fcitx5.android.input.candidates.sentence.VerifiedSentencePrefix
import org.fcitx.fcitx5.android.input.candidates.sentence.SentenceWordSources
import org.fcitx.fcitx5.android.input.PasswordFieldPolicy
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import timber.log.Timber

/** Per-strip sentence and syllable jobs. A new spelling invalidates both the decoder
 * ticket and the short-prefix results before another page can use them. */
internal class StripSentenceQueries(
    private val host: StripCandidateQueries.Host,
    private val sentenceDecodeEnabled: () -> Boolean,
) {
    /**
     * 学习记忆：这条全拼码下用户亲手选过的整词。
     *
     * `usage.tsv` 里早就记着 `chenlong 陈隆`，但读取只发生在 [sentenceExtraWords] 的末尾附加
     * 位置（第 8 位之后），候选条只显示前 7 个，于是「学过的词」永远看不见。这里直接向
     * [org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker.wordsForCode] 取词，并且只接受
     * 「汉字数 == 音节数」的整词，避免把半截学习记录提上来。
     */
    private var usageLoad: Job? = null

    // Never wait on the storage lock from the frame callback. A refresh only
    // invalidates the live strip, never publishes words from the previous code.
    private fun learnedSource(code: String, limit: Int): List<String> {
        val ranker = UserCandidateRanker.get(host.context)
        if (ranker.usageReady) return ranker.wordsForCode(code, limit)
        if (usageLoad?.isActive != true) {
            val service = host.service
            val owner = service.inputSessionId
            usageLoad = service.lifecycleScope.launch {
                withContext(Dispatchers.IO) { ranker.awaitUsageLoaded() }
                if (owner == service.inputSessionId && service.isInputViewShown &&
                    !host.englishMode && host.panelPreedit.isNotEmpty() && ranker.usageReady &&
                    PasswordFieldPolicy.allowsLearning(service.currentInputEditorInfo)) host.requestRender()
            }
        }
        return emptyList()
    }

    fun learnedWordsForPreedit(preedit: String): List<String> {
        val letters = preedit.lowercase().filter { it in 'a'..'z' }
        if (letters.length < 2) return emptyList()
        val syllables = runCatching {
            org.fcitx.fcitx5.android.input.preedit.CommitRemainderPlanner.syllablesOf(letters)
        }.getOrNull() ?: return emptyList()
        if (syllables.size < 2) return emptyList()
        val words = runCatching {
            learnedSource(letters, LEARNED_CANDIDATE_LIMIT)
        }.getOrDefault(emptyList())
        if (words.isEmpty()) return emptyList()
        return words.filter { word ->
            word.isNotEmpty() &&
                word.codePointCount(0, word.length) == syllables.size &&
                word.all { it in '\u4e00'..'\u9fff' }
        }
    }

    private var backupPool: List<String> = emptyList()
    private var backupScores: Map<String, Double> = emptyMap()

    fun sentenceScores(code: String, pool: List<String>): Map<String, Double> {
        if (code != sentenceDecodePreedit) return emptyMap()
        if (pool != backupPool) {
            backupPool = pool.toList()
            backupScores = emptyMap()
        }
        return backupScores
    }

    private var sentenceDecodeJob: Job? = null
    private var sentenceDecodePreedit = ""
    private var decodeTicket: DecodeTicket? = null
    private var decodedSentences: List<String> = emptyList()
    var nativeSentenceAlternatives = NativeSentencePresentation.Empty
        private set
    private var prefixJob: Job? = null
    private var prefixQuery = ""
    private var prefixWords: List<String> = emptyList()

    fun clear() {
        clearSentenceDecode()
        prefixJob?.cancel()
        prefixJob = null
        prefixQuery = ""
        prefixWords = emptyList()
    }

    fun syllableWords(query: String, prefix: Boolean): List<String> {
        val ticket = if (prefix) "$query*" else query
        if (prefixQuery == ticket) return prefixWords
        prefixJob?.cancel()
        prefixQuery = ticket
        val cold = SingleSyllableChars.exactCharactersIfReady(query) == null
        prefixWords = if (prefix) SingleSyllableChars.frequentLetters(query) else emptyList()
        val session = host.service.inputSessionId
        val spelling = host.panelPreedit
        prefixJob = host.service.lifecycleScope.launch {
            val words = try {
                SingleSyllableChars.rankedOnWorker(query, if (prefix) 6 else 24, prefix)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Could not rank single-syllable Pinyin candidates")
                emptyList()
            }
            if (host.service.inputSessionId != session || prefixQuery != ticket || host.panelPreedit != spelling) {
                return@launch
            }
            val next = if (prefix) InitialCandidateStrip.refine(prefixWords, words) else words
            if (next != prefixWords || cold && SingleSyllableChars.exactCharactersIfReady(query) != null) {
                prefixWords = next
                host.requestRender()
            }
        }
        return prefixWords
    }

    private fun clearSentenceDecode() {
        decodeTicket = null
        backupPool = emptyList()
        backupScores = emptyMap()
        sentenceDecodeJob?.cancel()
        sentenceDecodeJob = null
        sentenceDecodePreedit = ""
        decodedSentences = emptyList()
        nativeSentenceAlternatives = NativeSentencePresentation.Empty
    }

    fun decodedSentenceWords(preedit: String): List<String> {
        if (preedit.length < 2) return emptyList()
        val lexiconGeneration = NineKeyLexicon.generation()
        val session = host.service.inputSessionId
        val connection = host.service.currentInputConnection
        val editGeneration = host.service.directEditGeneration
        val ticket = DecodeTicket(preedit, lexiconGeneration, session, editGeneration, connection)
        if (decodeTicket?.matches(ticket) == true) return decodedSentences
        clearSentenceDecode()
        if (connection == null) return emptyList()
        decodeTicket = ticket
        sentenceDecodePreedit = preedit
        fun isCurrent(): Boolean =
            decodeTicket === ticket && ticket.current(
                host.service.inputSessionId, host.service.directEditGeneration, host.service.currentInputConnection
            ) &&
                sentenceDecodePreedit == preedit && host.panelPreedit == preedit &&
                !host.englishMode && !host.preeditHadCommittedPart && !NineKeyLocalCandidates.hasLocalChips() &&
                NineKeyLocalCandidates.preedit() == null && sentenceDecodeEnabled()

        sentenceDecodeJob = host.service.lifecycleScope.launch {
            // The frame gate already skipped intermediate echoes of a burst.
            // Retain a longer debounce on short, ambiguous prefixes.
            delay(if (preedit.length >= 12) 24L else 75L)
            if (!isCurrent()) return@launch
            val words = try {
                SentenceCandidates.decode(preedit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Could not decode sentence candidates")
                emptyList()
            }
            if (!isCurrent()) {
                return@launch
            }
            if (NineKeyLexicon.generation() != lexiconGeneration) {
                host.requestRender()
                return@launch
            }
            decodedSentences = words
            val model = org.fcitx.fcitx5.android.data.lm.NeuralLm.get()
            if (model != null && !PasswordFieldPolicy.isPassword(host.service.currentInputEditorInfo)) {
                launch rerank@{
                    delay(100)
                    if (!isCurrent()) return@rerank
                    val pool = backupPool
                    val scores = withContext(Dispatchers.Default) {
                        org.fcitx.fcitx5.android.input.candidates.sentence.SentenceBackupOrder.scores(
                            pool, model::containsToken
                        ) { tokens ->
                            ensureActive()
                            model.score(tokens)
                        }
                    }
                    if (scores.isNotEmpty() && pool === backupPool && isCurrent() && NineKeyLexicon.generation() == lexiconGeneration) {
                        backupScores = scores
                        host.requestRender()
                    }
                }
            }
            if (words.isNotEmpty()) host.requestRender()

            if (preedit.length !in 10..48 || preedit.any { it !in 'a'..'z' && it != '\'' }) return@launch
            // Supplement only after a pause, so this extra native query stays off the typing path.
            delay(145)
            if (!isCurrent() || NineKeyLexicon.generation() != lexiconGeneration ||
                PasswordFieldPolicy.isPassword(host.service.currentInputEditorInfo)
            ) return@launch
            val query = RemainderCandidateFilter.normalize(preedit)
            fun matchesLongReading(text: String): Boolean =
                text.length >= 5 && text.all { it in '㐀'..'鿿' } &&
                    RemainderCandidateFilter.pinyinOf(text) == query

            val enginePage = host.engineBaseTexts
            val nativeSentences = enginePage.asSequence().distinct()
                .filter(::matchesLongReading).toList()
            if (nativeSentences.isEmpty()) return@launch
            val additional = if (nativeSentences.size == 1) {
                try {
                    host.service.nativeSentenceAlternatives(preedit)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Timber.w(error, "Could not supplement native sentence candidates")
                    emptyList()
                }
            } else {
                emptyList()
            }
            if (!isCurrent() || NineKeyLexicon.generation() != lexiconGeneration) return@launch
            if (!enginePage.contentEquals(host.engineBaseTexts)) return@launch
            val known = enginePage.toHashSet()
            // This native lookup compares each complete candidate's dictionary reading with the query.
            val alternatives = additional.asSequence()
                .filter { it.length >= 5 && it.all { ch -> ch in '㐀'..'鿿' } }
                .filter { !HiddenCandidates.isHidden(it) && known.add(it) }
                .take(2).toList()
            if (alternatives.isEmpty() && nativeSentences.size == 1) return@launch
            val presentation = withContext(Dispatchers.Default) {
                val options = NativeSentencePresentation.fromExactReadings(
                    nativeSentences, alternatives, CharBigramScorer::supportsChangedPair
                )
                val full = NineKeyLexicon.current()?.full
                if (full != null && options.anchor.length >= 4) {
                    options.copy(verifiedPrefix = VerifiedSentencePrefix.find(options.anchor, preedit, full::pinyinOf))
                } else {
                    options
                }
            }
            if (!isCurrent() || NineKeyLexicon.generation() != lexiconGeneration) return@launch
            if (!enginePage.contentEquals(host.engineBaseTexts)) return@launch
            nativeSentenceAlternatives = presentation
            host.requestRender()
        }
        return emptyList()
    }

    /**
     * P0-2: whole-run words for the 26-key sentence path.
     *
     * [SentenceCandidates] can only see single characters per syllable slot, so a word the user
     * actually uses (中国电信 from the t9 table, 品牌/地名 from the hotword pack) can never be
     * spelled out. This merges the same run from the t9 table (`NineKeyFull.appendExact`, a binary
     * search), the hotword prefix index, and — once a read-only index exists — the learning store
     * into [SentenceWordSources.latticeLookup]-compatible words, capped and deduped.
     *
     * Pure lookups on indexed tables, no scanning: at most four segmentations × 24 words per
     * source. Any failure degrades to "no extra words" and never breaks the primary candidates.
     */
    fun sentenceExtraWords(preedit: String, combinations: MutableSet<String>,
                           onPrimary: (List<String>) -> Unit): List<String> {
        val letters = preedit.lowercase().filter { it in 'a'..'z' }
        if (letters.length < 4) return emptyList()
        val snapshot = NineKeyLexicon.current() ?: return emptyList()
        val paths = LinkedHashSet<List<String>>(PinyinLattice.MAX_PATHS + 1)
        CandidateSyllableText.syllables(preedit)
            ?.takeIf { it.size in SentenceWordSources.MIN_SYLLABLES..SentenceWordSources.MAX_SYLLABLES }
            ?.let(paths::add)
        paths.addAll(PinyinLattice.segmentations(preedit, NineKeySyllables.current()))
        if (paths.isEmpty()) return emptyList()
        val primary = paths.first()
        if (primary.size in 4..6 && primary.joinToString("") == letters) onPrimary(primary)
        val words = LinkedHashSet<String>(SentenceWordSources.MAX_EXTRA_WORDS)
        // Memoize only raw sources within this frame. Syllable boundaries
        // still select different combinations, and no editor data survives.
        val entries = HashMap<String, List<Pair<String, String>>>()
        val hot = HashMap<String, List<String>>()
        val learned = HashMap<String, List<String>>()
        fun bucket(digits: String) = entries.getOrPut(digits) { snapshot.full.exactEntries(digits) }
        for (path in paths) {
            if (path.size !in SentenceWordSources.MIN_SYLLABLES..SentenceWordSources.MAX_SYLLABLES) continue
            SentenceWordSources.modalQuestion(path, ::bucket,
                org.fcitx.fcitx5.android.data.ranking.JiebaPos.current::posOf)
                ?.takeUnless(HiddenCandidates::isHidden)?.let(combinations::add)
            val pairs = if (path.size == 4) ArrayList<String>() else null
            val extra = runCatching {
                SentenceWordSources.extraWords(
                    syllables = path,
                    limit = SentenceWordSources.MAX_EXTRA_WORDS,
                    tableEntries = ::bucket,
                    collectCombination = { (pairs ?: combinations).add(it) },
                    hotwordWords = { pinyin ->
                        hot.getOrPut(pinyin) { HotwordCandidates.lookup(pinyin, SentenceWordSources.MAX_PER_SOURCE) }
                    },
                    learningWords = { letters ->
                        runCatching {
                            learned.getOrPut(letters) { learnedSource(letters, SentenceWordSources.MAX_PER_SOURCE) }
                        }.getOrDefault(emptyList())
                    },
                )
            }.getOrDefault(emptyList())
            if (!pairs.isNullOrEmpty()) {
                val readings = org.fcitx.fcitx5.android.input.candidates.CommonReadings.current
                val whole = readings.exactWords(letters)
                val endings = readings.exactWords(path[2] + path[3])
                combinations.addAll(org.fcitx.fcitx5.android.input.candidates.CandidateQuality.joins(
                    pairs, whole, endings))
            }
            for (word in extra) {
                if (words.add(word) && words.size >= SentenceWordSources.MAX_EXTRA_WORDS) {
                    return words.toList()
                }
            }
        }
        return words.toList()
    }
}
