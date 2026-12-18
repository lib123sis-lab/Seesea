/*
 * Copyright (C) 2026 Penguin Lexicon
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.fcitx.fcitx5.android.input.ninekey

/**
 * S3: read-only view over the `zh-bigram.bin` / `vocab.bin` assets.
 *
 * The implementation is supplied by the caller (the existing `BigramModel` adapter lives in the
 * candidates package and must not be modified by this task). Keeping the contract here means the
 * ranking layer stays a pure JVM function and can be unit tested without Android context.
 *
 * All methods are expected to be cheap: the design maps every lookup to an array index.
 */
internal interface NineKeyBigramScorer {
    /** Returns the vocabulary id for [word], or -1 when the word is unknown. */
    fun id(word: String): Int

    /** Raw unigram score (normalized log-probability) for [id]; -1 when [id] < 0. */
    fun unigram(id: Int): Float

    /**
     * Conditional posterior for `next` given `previous`, already normalized to 0..1.
     * Returns 0 when either word is unknown or the pair was never observed.
     */
    fun normalizedBigram(previous: String, next: String): Float

    /** No-op scorer used when the model is unavailable or disabled. */
    object NONE : NineKeyBigramScorer {
        override fun id(word: String): Int = -1
        override fun unigram(id: Int): Float = -1f
        override fun normalizedBigram(previous: String, next: String): Float = 0f
    }
}

/**
 * S3: next-word prediction supplied by the libime `zh_CN.lm.predict` path.
 *
 * The real implementation lives next to the engine bridge (the keyboard already has
 * `predictNext`); this layer only consumes the list, so ranking stays deterministic in tests.
 */
internal fun interface NineKeyPredictionProvider {
    fun predict(previous: String, limit: Int): List<String>

    companion object {
        val NONE = NineKeyPredictionProvider { _, _ -> emptyList() }
    }
}
