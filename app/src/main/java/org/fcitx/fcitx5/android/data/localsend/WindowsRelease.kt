// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.io.File
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.fcitx.fcitx5.android.data.update.ReleaseTransport
import org.fcitx.fcitx5.android.data.update.ReleaseTransport.Release

/** Public release only. No device identity, clipboard data or LAN addresses are sent. */
internal object WindowsRelease {
    private const val REPO = "lib123sis-lab/penguin-clipboard-sync"
    const val PAGE = "https://github.com/$REPO/releases/latest"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    val sourceCount get() = ReleaseTransport.sourceCount

    fun parse(body: String): Release {
        val metadata = ReleaseTransport.metadata(body)
        val tag = metadata.tag_name
        require(!metadata.draft && !metadata.prerelease && tag.matches(Regex("v[0-9]+([.][0-9]+){1,3}")))
        val stable = "Seesea-Windows-x64.exe"
        val name = if (metadata.assets.any { it.name == stable }) stable else "Seesea-$tag-Windows-x64.exe"
        val original = "https://github.com/$REPO/releases/download/$tag/$name"
        val asset = requireNotNull(metadata.assets.singleOrNull { it.name == name })
        require(asset.state == "uploaded" && asset.browser_download_url == original)
        require(asset.size in 1L..536870912L)
        val digest = requireNotNull(asset.digest)
        require(digest.matches(Regex("sha256:[a-f0-9]{64}")))
        return Release(name, asset.size, digest.substringAfter(':'), original)
    }

    // Shared network exits can exhaust GitHub's anonymous API quota.
    // Use the bundled checksum only while GitHub still marks this exact tag latest.
    internal fun confirmedFallback(location: String?): Release {
        val tag = "v0.70"
        require(location == "https://github.com/$REPO/releases/tag/$tag")
        val name = "Seesea-Windows-x64.exe"
        return Release(
            name, 79_743_719L, "55955afe12e74e5fdeef53bffbfa7b4de67fc726bdd3cdbe39b6b1a5501ff496",
            "https://github.com/$REPO/releases/download/$tag/$name"
        )
    }

    suspend fun latest(): Release = try {
        parse(ReleaseTransport.lookup(API))
    } catch (error: IOException) {
        currentCoroutineContext().ensureActive()
        val conn = URL(PAGE).openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = 6000
            conn.readTimeout = 6000
            conn.setRequestProperty("Cache-Control", "no-cache")
            if (conn.responseCode !in listOf(301, 302, 307, 308)) throw error
            confirmedFallback(conn.getHeaderField("Location"))
        } finally {
            conn.disconnect()
        }
    }

    suspend fun fetch(target: File, progress: (Int, Int) -> Unit): Release =
        ReleaseTransport.fetch(latest(), target, progress)
}
