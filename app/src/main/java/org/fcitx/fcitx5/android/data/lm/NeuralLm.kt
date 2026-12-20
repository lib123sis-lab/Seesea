/*
 * Copyright (C) 2025 Penguin IME
 *
 * This file is part of Fcitx5 for Android.
 *
 * Fcitx5 for Android is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Fcitx5 for Android is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Fcitx5 for Android.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.fcitx.fcitx5.android.data.lm

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import android.content.Context
import ai.onnxruntime.OrtSession
import timber.log.Timber
import java.nio.LongBuffer

/**
 * Optional word-level neural language model (a small GRU exported to int8 ONNX).
 *
 * The model is a pure reranker: it scores a candidate sentence as the average log10 probability of
 * every word given its predecessors, computed with a single forward pass. It is trained by
 * `tools/lm/train_neural_lm.py` and exported by `tools/lm/export_neural_lm.py`; without the asset
 * the class simply reports [isLoaded] = false and the decoder keeps its n-gram score untouched.
 *
 * Threading: ONNX sessions are not re-entrant, so [score] is synchronized. Callers run it on a
 * background executor and keep an eye on the length limit ([maxWords]).
 */
internal class NeuralLm private constructor(
    private val session: OrtSession,
    private val environment: OrtEnvironment,
    private val vocabulary: Map<String, Int>,
    private val maxWords: Int,
) {

    val isLoaded: Boolean get() = vocabulary.isNotEmpty()
    internal fun containsToken(word: String) = (vocabulary[word] ?: 0) > 0

    /**
     * Average log10 P(word | prefix) for [words]; `null` when the model cannot score the sequence.
     *
     * The first word has no prefix and is skipped, so a single-word candidate yields 0.0 (neutral)
     * and the reranker never invents evidence out of nothing.
     */
    fun score(words: List<String>): Double? {
        if (!isLoaded || words.size < 2) return null
        val window = if (words.size > maxWords) words.subList(words.size - maxWords, words.size) else words
        val ids = LongArray(maxWords) { 0L }
        for (index in window.indices) {
            ids[index] = (vocabulary[window[index]] ?: 0).toLong()
        }
        val shape = longArrayOf(1L, maxWords.toLong())
        return runCatching {
            synchronized(this) {
                OnnxTensor.createTensor(environment, LongBuffer.wrap(ids), shape).use { tensor ->
                    session.run(mapOf(INPUT to tensor)).use { result ->
                        @Suppress("UNCHECKED_CAST")
                        val logits = (result[0].value as Array<Array<FloatArray>>)[0]
                        var sum = 0.0
                        var counted = 0
                        for (index in 1 until window.size) {
                            val row = logits[index - 1]
                            val target = vocabulary[window[index]] ?: 0
                            if (target <= 0) continue
                            var max = Float.NEGATIVE_INFINITY
                            for (value in row) if (value > max) max = value
                            var expSum = 0.0
                            for (value in row) expSum += Math.exp((value - max).toDouble())
                            val logZ = max + Math.log(expSum)
                            sum += (row[target] - logZ) / LN10
                            counted++
                        }
                        if (counted == 0) 0.0 else sum / counted
                    }
                }
            }
        }.onFailure { Timber.w(it, "neural lm score failed") }.getOrNull()
    }


    companion object {
        private const val LN10 = 2.302585092994046
        private const val INPUT = "input_ids"
        @Volatile
        private var instance: NeuralLm? = null

        fun get(): NeuralLm? = instance

        /** Load a matching model and vocabulary straight from the running APK on the warmup worker. */
        @Synchronized
        fun installFromAssets(context: Context): NeuralLm? {
            instance?.let { return it }
            val app = context.applicationContext
            return runCatching {
                val words = app.assets.open("ranking/${RankingAssets.VOCAB}").bufferedReader().useLines { lines ->
                    lines.mapIndexed { index, word -> word to index }.toMap()
                }
                require(words.isNotEmpty())
                val env = OrtEnvironment.getEnvironment()
                val session = OrtSession.SessionOptions().use { options ->
                    options.setIntraOpNumThreads(2)
                    options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    val model = runCatching { RankingAssets.map(app, RankingAssets.MODEL) }.getOrNull()
                    if (model != null) env.createSession(model, options)
                    else app.assets.open("ranking/${RankingAssets.MODEL}").use {
                        env.createSession(it.readBytes(), options)
                    }
                }
                NeuralLm(session, env, words, words.size.coerceAtMost(32)).also {
                    instance = it
                    RankingAssets.retireNeural(app.filesDir)
                    Timber.i("neural lm loaded vocab=%d", words.size)
                }
            }.onFailure { Timber.w(it, "neural lm load failed") }.getOrNull()
        }

        @Synchronized
        fun forget() {
            runCatching { instance?.session?.close() }
            instance = null
        }
    }
}
