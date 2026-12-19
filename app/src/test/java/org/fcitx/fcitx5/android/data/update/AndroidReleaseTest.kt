// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import org.junit.Assert.*
import org.junit.Test

class AndroidReleaseTest {
    private val url = "https://github.com/lib123sis-lab/Seesea/releases/download/v0.70/Seesea-0.70-arm64-v8a.apk"
    private val digest = "ef0e1c403f9f7f7481187f3446edb6621e685808b57050d0d3d9bbbd3105358d"
    private val asset = """{"name":"Seesea-0.70-arm64-v8a.apk","size":816714604,"state":"uploaded","browser_download_url":"$url","digest":"sha256:$digest"}"""
    private val body = """{"tag_name":"v0.70","draft":false,"prerelease":false,"assets":[$asset]}"""

    @Test fun compareNumericVersions() {
        assertTrue(AndroidRelease.newer("0.70", "0.69.9"))
        assertTrue(AndroidRelease.newer("0.70.10", "0.70.9"))
        assertFalse(AndroidRelease.newer("0.70", "0.70.0"))
        assertFalse(AndroidRelease.newer("0.70", "1.0"))
    }

    @Test fun mirrorsThenOriginal() {
        val release = AndroidRelease.parse(body)
        assertEquals("0.70", release.version)
        assertEquals(digest, release.asset.sha256)
        assertEquals(816714604L, release.asset.size)
        assertEquals(url, release.asset.urls.last())
        assertTrue(release.asset.urls.first().endsWith("/$url"))
    }

    @Test fun rejectUnexpectedMetadata() {
        for (invalid in listOf(body.replace("false", "true"), body.replace("v0.70", "v0.71"),
            body.replace("github.com", "example.org"), body.replace(digest, "bad"),
            body.replace("816714604", "0"), body.replace("uploaded", "pending"),
            body.replace(asset, "$asset,$asset"), body.replace("arm64", "x86"))) {
            assertTrue(runCatching { AndroidRelease.parse(invalid) }.isFailure)
        }
    }
}
