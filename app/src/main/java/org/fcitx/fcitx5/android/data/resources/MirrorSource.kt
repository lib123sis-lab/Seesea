// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.resources

import java.io.InputStream

/** Mirror-first URL order for pinned GitHub release assets. */
object MirrorSource : FilePackManager.Source {
    private const val GITHUB = "https://github.com/"
    private val prefixes = listOf(
        "https://ghfast.top/",
        "https://gh-proxy.com/"
    )

    private val https = FilePackManager.HttpsSource()

    override fun downloadUrls(url: String): List<String> =
        if (url.startsWith(GITHUB, ignoreCase = true)) prefixes.map { it + url } + url else listOf(url)

    override fun open(url: String, cancelled: FilePackManager.Cancellation): InputStream =
        https.open(url, cancelled)

    override fun openRange(
        url: String,
        start: Long,
        end: Long,
        cancelled: FilePackManager.Cancellation
    ): InputStream = https.openRange(url, start, end, cancelled)
}
