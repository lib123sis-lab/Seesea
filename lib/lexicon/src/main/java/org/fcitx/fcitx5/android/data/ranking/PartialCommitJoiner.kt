// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.ranking

/** A ranker can receive selections from both the IME and its writer thread. */
class PartialCommitJoiner {
    private companion object {
        const val WINDOW_MS = 4_000L
    }

    /**
     * 半截提交：候选只覆盖了码的一部分。
     *
     * 打 chenlong 选「陈」时，26 键记下来的是 chenlong→陈 —— 整串码挂在一个字上，
     * 于是真词「陈隆」永远进不了库，而「陈」反而被喂成整串输入的首选。
     * 这里把这种提交先扣住，等紧跟着的下一个字补齐同一个码，再合成一条词组记录。
     */
    private data class PartialCommit(val word: String, val code: String, val atMs: Long)

    private val partialCommits = LinkedHashMap<String, PartialCommit>()

    /** 单字候选 + 多音节码，就只是一半。单音节码（sh、ni、28926）不算。 */
    private fun isPartialCommit(word: String, code: String): Boolean =
        word.length == 1 && code.length > 4

    /** 合并结果：词 + 应该挂在哪个码下。 */
    data class Joined(val word: String, val code: String)

    /**
     * 返回要真正入库的词与码：需要等待时返回 null（先不入库）；补全时返回「前一个字 + 这个字」，
     * 并且码沿用半截提交那次的原码（打 chenlong 选 陈 → 再选 隆，词记在 chenlong 下，
     * 而不是剩下那截 long）。
     */
    @Synchronized
    fun resolve(word: String, code: String, now: Long): Joined? {
        // 后一个字的码是原码的后缀（chenlong → long），按后缀找回半截提交。
        val entries = partialCommits.entries.iterator()
        while (entries.hasNext()) {
            if (now - entries.next().value.atMs !in 0L..WINDOW_MS) entries.remove()
        }
        val pending = partialCommits.entries.lastOrNull { (key, _) ->
            key != code && (key.endsWith(code) || code.startsWith(key))
        }
        if (isPartialCommit(word, code)) {
            partialCommits.remove(code)
            partialCommits[code] = PartialCommit(word, code, now)
            return null
        }
        if (pending != null && word.length <= 2) {
            partialCommits.remove(pending.key)
            return Joined(pending.value.word + word, pending.value.code)
        }
        partialCommits.remove(code)
        // 非半截提交不产生第二条记录：字面事件由 record() 直接入库，这里返回 null，
        // 否则同一次选择会被写两遍（单次选择会被算成 2.0）。
        return null
    }
}
