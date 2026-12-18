/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * Shared source-fallback loop for every model download in this app.
 *
 * The three downloaders (sherpa voice models, voice packs and the retired translation model files) all walk a
 * host list and retry each host a few times before giving up. Keeping that loop in one place makes
 * the order and the retry policy a single, unit-testable decision instead of three copies that can
 * drift apart.
 */
object DownloadSources {

    /**
     * Runs [fetch] against every URL in [urls], in order, and returns the first successful result.
     *
     * Each URL is tried [attemptsPerUrl] times before moving on to the next one. That is what makes
     * a mirror list a real fallback: a throttled or temporarily broken host is abandoned after a
     * few attempts instead of blocking the download forever. Cancellation from the caller is
     * rethrown immediately and never treated as "try the next host".
     *
     * [onFailure] is invoked for every failed attempt so the downloaders can log which host failed.
     * When every attempt fails, the thrown [IOException] carries the last error as its cause.
     */
    suspend fun <T> attempt(
        urls: List<String>,
        attemptsPerUrl: Int,
        onFailure: (url: String, attempt: Int, error: Throwable) -> Unit = { _, _, _ -> },
        fetch: suspend (url: String) -> T,
    ): T {
        require(urls.isNotEmpty()) { "没有可用的下载源" }
        require(attemptsPerUrl > 0) { "attemptsPerUrl 必须为正数" }
        var lastError: Throwable? = null
        for (url in urls) {
            for (attempt in 1..attemptsPerUrl) {
                try {
                    return fetch(url)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    lastError = error
                    onFailure(url, attempt, error)
                }
            }
        }
        throw IOException("所有下载源均失败", lastError)
    }
}
