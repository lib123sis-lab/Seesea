// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import org.junit.Assert.*
import org.junit.Test

class AndroidReleaseTest {
    private val url = "https://github.com/lib123sis-lab/Seesea/releases/download/v0.70/Seesea-0.70-arm64-v8a.apk"
    private val digest = "ef0e1c403f9f7f7481187f3446edb6621e685808b57050d0d3d9bbbd3105358d"
    private val asset = """{"name":"Seesea-0.70-arm64-v8a.apk","size":816714604,"state":"uploaded","browser_download_url":"$url","digest":"sha256:$digest"}"""
    private val body = """{"tag_name":"v0.70","draft":false,"prerelease":false,"assets":[$asset]}"""

    @Test fun migrationRequiresSignedTargetMetadata() {
        val next = body.replace("0.70", "0.72").replace("\"draft\"", "\"body\":\"### 0.72 更新（1432）\\n- Migration guide\",\"draft\"")
        assertEquals(1432, AndroidRelease.migration(next).code)
        for (bad in listOf(body, next.replace("1432", "1431"), next.replace("0.72", "0.73"),
                next.replace("- Migration guide", ""), next.replace("uploaded", "pending"))) {
            assertTrue(runCatching { AndroidRelease.migration(bad) }.isFailure)
        }
    }

    @Test fun onlyCurrentReleaseNotesAreShown() {
        val body = "## Seesea\n\n### 0.70 更新（1422）\n\n- A\n- B\n\n### 安装\nolder"
        assertEquals("- A\n- B", AndroidRelease.summary(body, "0.70", 1422))
        assertEquals("new", AndroidRelease.summary("versionCode: 1422\nnew", "0.70", 1422))
    }

    @Test fun compareNumericVersions() {
        assertTrue(AndroidRelease.newer("0.70", "0.69.9"))
        assertTrue(AndroidRelease.newer("0.70.10", "0.70.9"))
        assertFalse(AndroidRelease.newer("0.70", "0.70.0"))
        assertFalse(AndroidRelease.newer("0.70", "1.0"))
    }

    @Test fun sameVersionBuildsAndPreviewPromotion() {
        val stable = body.replace("\"draft\"", "\"body\":\"### 0.70 更新（1412）\",\"draft\"")
        val preview = body.replace("v0.70", "v0.70-1422").replace("\"prerelease\":false", "\"prerelease\":true")
        val release = AndroidRelease.parse(stable)
        assertTrue(release.newerThan("0.70", 1402))
        assertFalse(release.newerThan("0.70", 1412))
        assertFalse(release.newerThan("0.71", 1402))
        assertFalse(AndroidRelease.parse(body).newerThan("0.70", 1402))
        val selected = AndroidRelease.select("[$stable,$preview]")
        assertTrue(selected.preview)
        assertEquals(1422, selected.code)
        assertTrue(selected.newerThan("0.70", 1412))
        assertFalse(selected.newerThan("0.70-debug", 1422))
        val promoted = stable.replace("### 0.70 更新（1412）", "versionCode: 1422")
        assertFalse(AndroidRelease.select("[$preview,$promoted]").preview)
        val invalid = preview.replace("uploaded","pending")
        assertFalse(AndroidRelease.select("[$stable,$invalid]").preview)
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
