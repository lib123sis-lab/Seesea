// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.content.Context

object HandwritingPreferences {
    private fun prefs(context: Context) = context.getSharedPreferences("input-tools", Context.MODE_PRIVATE)
    fun overlayWriting(context: Context) =
        prefs(context).getBoolean(KEY_OVERLAY_WRITING, true)

    private const val KEY_OVERLAY_WRITING = "handwriting-overlay-writing"

    /** H4 stroke cleanup before recognition; disabling it restores the raw pad bytes. */
    fun preprocessEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PREPROCESS, true)


    private const val KEY_PREPROCESS = "handwriting_preprocess"

    internal fun rerankWeights(context: Context): HandwritingRerankWeights = HandwritingRerankWeights(
        w1 = prefs(context).getFloat("handwriting-rerank-w1", 1.0f).toDouble(),
        w2 = prefs(context).getFloat("handwriting-rerank-w2", 0.12f).toDouble(),
        w3 = prefs(context).getFloat("handwriting-rerank-w3", 0.15f).toDouble(),
    )

    /** H2 master switch; off keeps the fused order untouched. */
    internal fun rerankEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_RERANK_ENABLED, true)

    private const val KEY_RERANK_ENABLED = "handwriting-rerank-enabled"
}
