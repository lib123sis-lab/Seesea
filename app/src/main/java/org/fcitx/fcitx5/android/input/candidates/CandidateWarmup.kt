/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package org.fcitx.fcitx5.android.input.candidates

import android.content.Context
import android.os.SystemClock
import androidx.annotation.WorkerThread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.data.correction.SpellSuggest
import org.fcitx.fcitx5.android.data.lexicon.PinyinAbbrevIndex
import org.fcitx.fcitx5.android.data.ranking.ContextScorerLoader
import org.fcitx.fcitx5.android.data.ranking.InstalledCandidateRanker
import org.fcitx.fcitx5.android.data.ranking.JiebaPos
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 候选链冷启动预热。
 *
 * 用户反馈（m03235）：第一次输入 `hsxqw` 出「黑色星期五」时会卡一下，第二次就顺了。
 * 原因是首帧候选要走的三张表都是懒加载：
 * - `pinyin/abbrev-letters.tsv`（26 键简拼，约 5000 行）；
 * - `ranking/jieba-pos.tsv`（三.5 词性小词典，553KB）；
 * - `zh_CN.lm`（二.1 上下文 bigram，5.6MB）；
 * 外加拼写建议的读音表与九键 emoji 表。任何一张在按键帧里读盘都会让首帧掉帧。
 *
 * 默认输入法在应用启动后异步预热，服务首次创建时兜底，按固定顺序、单线程执行，
 * 只跑一次；重复调用直接返回。读失败只记日志，不阻塞输入。
 */
internal object CandidateWarmup {

    private val started = AtomicBoolean(false)
    private val engineReady = CompletableDeferred<Long>()
    private val firstSpelling = FirstSpellingWindow()

    fun onSpellingInput() {
        firstSpelling.onInput(SystemClock.uptimeMillis())
    }

    internal fun afterTrimDelay(firstRequest: Long) =
        firstSpelling.afterTrimDelay(firstRequest, SystemClock.uptimeMillis())

    fun onFirstEngineReady() {
        firstSpelling.onEngineReady()
        engineReady.complete(SystemClock.uptimeMillis())
    }

    /**
     * 固定的预热顺序（顺序本身是契约：先做首键必需的小表，再做只有长句/纠错才用的大表）。
     * 抽成常量便于单测断言「顺序 + 幂等」，也方便报告里引用阶段名。
     */
    internal val STAGES: List<String> = listOf(
        "abbrev-letters",
        "single-syllable-chars",
        "nine-key-lexicon",
        "common-readings",
        "word-bigram",
        "jieba-pos",
        "spell-lexicon",
        "context-scorer",
        "nine-key-emoji",
        "candidate-ranker",
        "lm-cache",
        "english-bigram",
        "t9-english",
        "hotword-pack",
        "neural-lm",
        "fuzzy-learning",
    )

    fun start(context: Context, scope: CoroutineScope) {
        if (!started.compareAndSet(false, true)) return
        StartupTrace.mark("warmup.start")
        scope.launch(Dispatchers.IO) {
            run(context.applicationContext)
        }
    }

    /** 进程内是否已经跑过（无论成功失败），供 IME 侧判断要不要再等一次。 */
    fun isStarted(): Boolean = started.get()

    @WorkerThread
    private suspend fun run(context: Context) {
        val app = context.applicationContext
        val ledger = WarmupLedger(STAGES)
        val primaryStart = SystemClock.uptimeMillis()
        warm(ledger, "abbrev-letters") { PinyinAbbrevIndex.install(app) }
        warm(ledger, "single-syllable-chars") { SingleSyllableChars.warm() }
        warm(ledger, "nine-key-lexicon") { NineKeyLexicon.prewarm(app) }
        // The small primary indexes above are available even while native startup
        // competes for CPU. Begin the full corpus as soon as a key needs it.
        firstSpelling.waitForCore(firstSpelling.coreBudget(SystemClock.uptimeMillis() - primaryStart))
        warm(ledger, "common-readings") { CommonReadings.install(app) }
        warm(ledger, "word-bigram") {
            org.fcitx.fcitx5.android.data.lm.WordBigramProvider.install(app)
        }
        warm(ledger, "jieba-pos") { JiebaPos.install { path -> app.assets.open(path) } }
        warm(ledger, "spell-lexicon") { SpellSuggest.defaultLexicon() }
        warm(ledger, "context-scorer") { ContextScorerLoader.open(app) }
        warm(ledger, "nine-key-emoji") { NineKeyEmoji.load(app) }
        warm(ledger, "candidate-ranker") { InstalledCandidateRanker.install(app) }
        warm(ledger, "lm-cache") { org.fcitx.fcitx5.android.data.lm.LmCache.install(app) }
        // Native configuration and the first spelling share a constrained CPU.
        // Yield before loading secondary dictionaries, without holding any read lock.
        val ready = withTimeoutOrNull(15_000L) { engineReady.await() }
        suspend fun yieldToSpelling() {
            if (ready == null) return
            while (true) {
                val pause = firstSpelling.secondaryDelay(ready, SystemClock.uptimeMillis())
                if (pause == 0L) return
                delay(pause)
            }
        }
        yieldToSpelling()
        warm(ledger, "english-bigram") { org.fcitx.fcitx5.android.data.lm.EnglishBigram.load(app) }
        yieldToSpelling()
        warm(ledger, "t9-english") {
            org.fcitx.fcitx5.android.input.candidates.horizontal.T9EnglishSuggestions.load(app)
        }
        yieldToSpelling()
        warm(ledger, "hotword-pack") { HotwordCandidates.install(app) }
        // The optional neural reranker can take seconds on a translated ABI. Do
        // not compete with native dictionary loading. Never wait on the UI or
        // engine thread, and still finish this worker if startup was cancelled.
        if (ready != null) {
            while (true) {
                val remaining = firstSpelling.remaining(ready, SystemClock.uptimeMillis())
                if (remaining == 0L) break
                delay(remaining)
            }
        }
        warm(ledger, "neural-lm") {
            if (org.fcitx.fcitx5.android.input.adaptive.AdaptiveInputPolicy.canPrewarm)
                org.fcitx.fcitx5.android.data.lm.NeuralLm.installFromAssets(app)
        }
        warm(ledger, "fuzzy-learning") {
            org.fcitx.fcitx5.android.data.ranking.FuzzyPreference.get(app).syncEnabled(app)
        }
        // Readiness is delivered by NineKeyLexicon. Don't occupy an IO worker
        // polling for a diagnostic lookup after the real warm-up is complete.
    }

    private inline fun warm(ledger: WarmupLedger, name: String, block: () -> Unit) {
        if (!ledger.begin(name)) return
        val start = System.nanoTime()
        val ok = runCatching(block).isSuccess
        val ms = (System.nanoTime() - start) / 1_000_000
        ledger.complete(name)
        StartupTrace.mark("warmup.$name")
        Timber.i("candidate warmup: %s %s in %dms", name, if (ok) "ok" else "failed", ms)
    }
}

/**
 * 预热进度账本：保证每个阶段只跑一次，并且记录顺序（顺序是契约的一部分，见 [CandidateWarmup.STAGES]）。
 *
 * 纯 JVM，不依赖 Android，单测直接构造即可验证「顺序 + 幂等」。
 */
internal class WarmupLedger(private val stages: List<String>) {

    private val order = LinkedHashSet<String>(stages.size)

    /** 第一次 [begin] 某个阶段时返回 true；重复或未知阶段返回 false（调用方应当跳过）。 */
    fun begin(stage: String): Boolean = stage in stages && order.add(stage)

    fun complete(stage: String) {
        // begin 已经登记过，这里只是语义占位：将来若阶段改成异步，完成与开始要分开记。
    }

    fun isStarted(stage: String): Boolean = stage in order

    fun started(): List<String> = ArrayList(order)

    fun pending(): List<String> = stages.filter { it !in order }

    fun isComplete(): Boolean = order.size == stages.size
}
