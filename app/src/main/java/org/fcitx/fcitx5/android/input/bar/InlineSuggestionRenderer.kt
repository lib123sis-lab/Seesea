/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar

import android.os.Build
import android.util.Size
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlineContentView
import androidx.annotation.RequiresApi
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.input.inline.InlineRenderGeneration
import splitties.dimensions.dp
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import android.content.Context
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.bar.ui.idle.InlineSuggestionsUi

/** Discard stale asynchronous autofill results when the editor changes. */
@RequiresApi(Build.VERSION_CODES.R)
internal class InlineSuggestionRenderer(
    private val context: Context,
    private val service: FcitxInputMethodService,
    private val content: () -> InlineSuggestionsUi,
    private val presenceChanged: (Boolean) -> Unit,
) {
    private val inlineGeneration = InlineRenderGeneration()
    private var inlineInflationJob: Job? = null
    private val suggestionSize by lazy {
        Size(ViewGroup.LayoutParams.WRAP_CONTENT, context.dp(KawaiiBarComponent.HEIGHT))
    }

    private val directExecutor by lazy {
        Executor { it.run() }
    }

    fun clear() {
        inlineGeneration.invalidate()
        inlineInflationJob?.cancel()
        inlineInflationJob = null
        content().clear()
        presenceChanged(false)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleInlineSuggestions(response: InlineSuggestionsResponse): Boolean {
        clear()
        val suggestions = response.inlineSuggestions
        if (suggestions.isEmpty()) return true
        val connection = service.currentInputConnection ?: return true
        val session = service.inputSessionId
        val ticket = inlineGeneration.begin(session, connection)
        var pinned: InlineSuggestion? = null
        val scrollable = mutableListOf<InlineSuggestion>()
        var extraPinnedCount = 0
        suggestions.take(32).forEach {
            if (it.info.isPinned) {
                if (pinned == null) {
                    pinned = it
                } else {
                    scrollable.add(extraPinnedCount++, it)
                }
            } else {
                scrollable.add(it)
            }
        }
        inlineInflationJob = service.lifecycleScope.launch {
            val pinnedView = async { pinned?.let { inflateInlineContentView(it) } }
            val views = scrollable.map { s ->
                async {
                    inflateInlineContentView(s)
                }
            }.awaitAll()
            val resolvedPinned = pinnedView.await()
            if (!inlineGeneration.accepts(ticket, service.inputSessionId, service.currentInputConnection)) return@launch
            content().setPinnedView(resolvedPinned)
            content().setScrollableViews(views)
            presenceChanged(resolvedPinned != null || views.any { it != null })
        }
        return true
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun inflateInlineContentView(suggestion: InlineSuggestion): InlineContentView? {
        return withTimeoutOrNull(3_000) { suspendCancellableCoroutine { c ->
            // callback view might be null
            suggestion.inflate(context, suggestionSize, directExecutor) { v ->
                if (c.isActive) c.resume(v)
            }
        } }
    }
}
