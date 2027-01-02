// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.runBlocking
import java.io.IOException

class AndroidReleaseTest {
    private val url = "https://github.com/lib123sis-lab/Seesea/releases/download/v0.70/Seesea-0.70-arm64-v8a.apk"
    private val digest = "ef0e1c403f9f7f7481187f3446edb6621e685808b57050d0d3d9bbbd3105358d"
    private val asset = """{"name":"Seesea-0.70-arm64-v8a.apk","size":816714604,"state":"uploaded","browser_download_url":"$url","digest":"sha256:$digest"}"""
    private val body = """{"tag_name":"v0.70","draft":false,"prerelease":false,"assets":[$asset]}"""

    @Test fun announcementKeepsOnlyFreshStableUpdatesWithNotes() {
        val current = body.replace("\"draft\"", "\"body\":\"### 0.70 更新（1402）\\n- 示例说明\",\"draft\"")
        val now = 1_800_000_000_000L
        fun parse(release: String, at: Long = now) =
            AndroidRelease.announcement("""{"generatedAt":$at,"release":$release}""", now)
        assertEquals(AndroidRelease.parse(current), parse(current))
        for (wrong in listOf(body, current.replace("github.com", "example.net"),
            current.replace("false", "true"), current.replace(asset, "$asset,$asset"))) {
            assertThrows(IllegalArgumentException::class.java) { parse(wrong) }
        }
        assertThrows(IllegalArgumentException::class.java) { parse(current, now - 31L * 86400000) }
        assertThrows(IllegalArgumentException::class.java) { parse(current, now + 2L * 86400000) }
    }

    @Test fun corruptAnnouncementFallsBackAndBridgeBypassesIt() = runBlocking {
        val calls = mutableListOf<String>()
        val update = AndroidRelease.discover(false, "0.69", 1302) { url ->
            calls += url
            when (calls.size) {
                1 -> "YQ==\nYg==\n{}"
                2 -> throw IOException()
                else -> "[$body]"
            }
        }
        assertEquals("0.70", update.version)
        assertEquals(AndroidRelease.COMPACT, calls.first())
        assertTrue(calls.drop(1).all { it.endsWith("?per_page=3") })
        val bridge = AndroidRelease.discover(true, "0.71", 1422) { url ->
            assertTrue(url.endsWith("/tags/v0.72"))
            body.replace("0.70", "0.72").replace("\"draft\"", "\"body\":\"### 0.72 更新（1432）\\n- Migration guide\",\"draft\"")
        }
        assertEquals(1432, bridge.code)
    }

    @Test fun oversizedOrMalformedHistoryRetriesOneStableObject() = runBlocking {
        val stable = body.replace("\"draft\"", "\"body\":\"### 0.70 更新（1402）\\n- 示例说明\",\"draft\"")
        for (oversize in listOf(false, true)) {
            val calls = mutableListOf<String>()
            val update = AndroidRelease.discover(false, "0.69", 1302) { uri ->
                calls += uri
                when {
                    uri == AndroidRelease.COMPACT -> throw IOException("offline")
                    uri.endsWith("?per_page=3") && oversize ->
                        ReleasePayload.read(ByteArray(ReleasePayload.LIMIT + 1).inputStream()) {}
                    uri.endsWith("?per_page=3") -> "[{broken"
                    uri.endsWith("/releases/latest") -> stable
                    else -> error(uri)
                }
            }
            assertEquals(AndroidRelease.parse(stable), update)
            assertEquals(3, calls.size)
            assertEquals("- 示例说明", update.notes)
        }
    }

    @Test fun olderBackfillsCannotMaskLatestAndPreviewIsNotStable() = runBlocking {
        val stable = body.replace("\"draft\"", "\"body\":\"### 0.70 更新（1402）\\n- 示例说明\",\"draft\"")
        val older = body.replace("0.70", "0.68")
        val preview = stable.replace("v0.70", "v0.70-1402").replace("\"prerelease\":false", "\"prerelease\":true")
        val update = AndroidRelease.discover(false, "0.69", 1302) { uri ->
            when {
                uri == AndroidRelease.COMPACT -> "broken"
                uri.endsWith("?per_page=3") -> "[$older]"
                uri.startsWith("https://api.github.com/") -> preview
                else -> stable
            }
        }
        assertEquals(AndroidRelease.parse(stable), update)
        assertFalse(update.preview)
    }

    @Test fun noUpdateOfflineAndCancellationDoNotProduceFalseUpdates() = runBlocking {
        var attempts = 0
        val same = AndroidRelease.discover(false, "0.70", 1402) { uri ->
            attempts++
            if (uri == AndroidRelease.COMPACT) throw IOException()
            "[$body]"
        }
        assertFalse(same.newerThan("0.70", 1402))
        assertEquals(2, attempts)
        val offline = runCatching {
            AndroidRelease.discover(false, "0.70", 1402) { throw IOException("offline") }
        }
        assertTrue(offline.exceptionOrNull() is IOException)
        val cancelled = runCatching {
            AndroidRelease.discover(false, "0.70", 1402) { throw kotlinx.coroutines.CancellationException() }
        }
        assertTrue(cancelled.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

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

    @Test fun pendingSummarySurvivesProcessDeathAndFiltersStaleOrInvalidAssets() {
        val update = AndroidRelease.parse(body).copy(code = 1422, notes = "改进手势\n优化输入")
        val payload = Json.encodeToString(update)
        assertEquals(update, UpdateChecks.pending(payload, "0.70", 1412))
        assertNull(UpdateChecks.pending(payload, "0.70", 1422))
        assertNull(UpdateChecks.pending(payload, "0.71", 1432))
        assertNull(UpdateChecks.pending(payload.replace("github.com", "invalid.example"), "0.69", 1402))
        assertNull(UpdateChecks.pending(payload.replace(digest, "short"), "0.69", 1402))
        assertNull(UpdateChecks.pending(null, "0.69", 1402))
        assertNull(UpdateChecks.pending("invalid", "0.69", 1402))
    }

    @Test fun summaryUsesOnlyDetectedBuildAndRemovesDownloadMarkup() {
        val notes = "版本说明\n### 0.70 更新 (1422)\n- **手势**\n- [按键](https://example.org)\n---\n### 0.70 更新（1412）\n旧内容"
        assertEquals("- 手势\n- 按键", AndroidRelease.summary(notes, "0.70", 1422))
        val blank = "## 0.70 更新（1422）\n\n### 0.70 更新（1412）\n旧内容"
        assertEquals("", AndroidRelease.summary(blank, "0.70", 1422))
        val metadata = body.dropLast(1) + ""","body":"## 0.70 更新（1422）\n新内容"}"""
        assertEquals(1422, AndroidRelease.parse(metadata).code)
        assertEquals("新内容", AndroidRelease.parse(metadata).notes)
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
