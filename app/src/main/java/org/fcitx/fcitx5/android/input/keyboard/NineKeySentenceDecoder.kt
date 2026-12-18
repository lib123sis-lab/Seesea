// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import org.fcitx.fcitx5.android.core.DebugBus
import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.fcitx.fcitx5.android.data.lm.WordBigramProvider
import org.fcitx.fcitx5.android.input.candidates.NineKeyCharacters
import org.fcitx.fcitx5.android.input.candidates.NineKeyLexicon
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs
import org.fcitx.fcitx5.android.input.ninekey.NineKeyDpWiring
import org.fcitx.fcitx5.android.input.ninekey.NineKeySegmentedCandidates

/** DP workers do not own UI lifetime or publication. */
internal object NineKeySentenceDecoder {
    /** 纯计算，不碰缓存、不改 UI；主线程与后台线程都会调用。 */
    fun computeDpSentences(
        buffer: String,
        snapshot: NineKeyLexicon.Snapshot,
        characters: NineKeyCharacters?,
    ): List<String> {
        val result = runCatching {
            NineKeyDpWiring.sentences(
                raw = buffer,
                snapshot = snapshot,
                charSource = { code -> characters?.entries(code).orEmpty() },
                abbrevLookup = { letters ->
                    // 卡顿整改：这里原来在按键路径上同步读 asset（首次几十毫秒）。简洁索引现在
                    // 由 attach 的后台线程预热；没就绪时本轮直接跳过简拼，下一次按键自然补上。
                    if (!PinyinAbbrevIndex.isLoaded()) {
                        emptyList()
                    } else {
                        PinyinAbbrevIndex.candidates(letters, NineKeyDpWiring.MAX_SENTENCES)
                            .map { it.first }
                    }
                },
                wordScorer = { word ->
                    // 词级 LM 参与整句组合排序：没有模型时返回 0，行为与旧版一致。
                    WordBigramProvider.get()?.takeIf { it.isLoaded }?.unigram(word)?.toDouble() ?: 0.0
                },
            )
        }.getOrElse {
            DebugBus.record(
                DebugBus.Level.WARN, "ninekey.dp.error", "${it.javaClass.simpleName}: ${it.message}"
            )
            return emptyList()
        }
        if (result.sentences.isEmpty() && result.skip != NineKeyDpWiring.Skip.NONE) {
            DebugBus.record(
                DebugBus.Level.DEBUG, "ninekey.dp.skip", "len=${buffer.length} reason=${result.skip}"
            )
        }
        return result.sentences
    }

    fun computeSegmentedPlan(
        buffer: String,
        context: Context,
        segmentReading: (String) -> String?,
    ): NineKeySegmentedCandidates.Plan? {
        // 两三位只可能切出一段，分段候选和普通候选完全重合，白跑一次 DP。
        if (buffer.length < MIN_DIGITS) return null
        if (buffer.length > NineKeyDpWiring.MAX_DIGITS_SYNC) return null
        if (!NineKeyPrefs.dpSentences(context)) return null
        val snapshot = NineKeyLexicon.current() ?: return null
        val characters = NineKeyCharacters.current()
        return try {
            NineKeySegmentedCandidates.plan(
                raw = buffer,
                snapshot = snapshot,
                charSource = { code -> characters?.entries(code).orEmpty() },
                readingOf = { word -> segmentReading(word) },
            )
        } catch (throwable: Throwable) {
            // 分段候选是增强项：词表在按键途中被换掉时宁可退回整句候选，也不能崩掉键盘。
            if (throwable is kotlinx.coroutines.CancellationException) throw throwable
            DebugBus.record(
                DebugBus.Level.WARN,
                "ninekey.segment.error",
                "${throwable.javaClass.simpleName}: ${throwable.message}",
            )
            null
        }
    }

    const val MIN_DIGITS = 4
}
