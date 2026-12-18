/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.pinyin

import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase

/**
 * User-invoked, narrow "kbky → 可不可以" first-candidate repair.
 *
 * Fcitx5 ranks custom phrases by their positive order (1 means first). Do not
 * change other keys or the user's native learned dictionary/history. Never run
 * this as a migration; it is opt-in and the UI must explain the kbky overwrite.
 *
 * If other enabled phrases share kbky, keep them but move them behind the
 * repaired phrase. Disabled phrases keep their disabled order and text.
 */
internal object KbkyFirstCandidate {
    private const val KEY = "kbky"
    private const val EXPECTED = "可不可以"

    fun repair(input: List<PinyinCustomPhrase>): List<PinyinCustomPhrase> {
        val result = input.toMutableList()
        val matching = input.withIndex().filter { it.value.key == KEY }
        val target = matching.firstOrNull { it.value.value == EXPECTED && it.value.enabled }
            ?: matching.firstOrNull { it.value.value == EXPECTED }
        val targetIndex = target?.index
        // If the enabled target already leads a unique, positive ranking, avoid
        // rewriting user-customized gaps (for example ranks 1, 5, 10).
        val enabled = matching.filter { it.value.enabled }
        if (target?.value?.enabled == true && target.value.order == 1 &&
            enabled.map { it.value.order }.distinct().size == enabled.size
        ) return input
        // Re-rank existing enabled kbky phrases even when the expected phrase is absent.
        // Otherwise the newly appended rank-1 phrase would collide with an existing rank-1.
        val others = matching.filter { it.index != targetIndex && it.value.enabled }
            .sortedWith(compareBy<IndexedValue<PinyinCustomPhrase>> { it.value.order }
                .thenBy { it.index })
        // Preserve user data and all custom phrases for other keys byte for byte.
        // An explicit repair may change the sort order *only* within kbky.
        for ((relative, indexed) in others.withIndex()) {
            result[indexed.index] = indexed.value.copy(order = relative + 2)
        }
        if (targetIndex != null) result[targetIndex] = target.value.copy(order = 1)
        else result.add(PinyinCustomPhrase(KEY, 1, EXPECTED))
        return result
    }

    fun alreadyCorrect(input: List<PinyinCustomPhrase>): Boolean = repair(input) == input
}
