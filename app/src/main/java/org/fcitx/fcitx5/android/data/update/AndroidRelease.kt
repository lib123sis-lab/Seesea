// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.GeneralSecurityException
import kotlinx.serialization.json.Json
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.fcitx.fcitx5.android.BuildConfig

internal object AndroidRelease {
    const val PACKAGE = "seesea.ime"
    private const val BRIDGE = "org.fcitx.fcitx5.android"
    internal const val SIGNER = "fa7523ce6804df3d308df77a675a01281d4bebb948000d2bfb84ae4d1c04f643"
    private const val REPO = "lib123sis-lab/Seesea"
    private const val API = "https://api.github.com/repos/$REPO/releases"
    internal const val COMPACT = "https://lib123sis-lab.github.io/Seesea/updates/latest.plan"
    private val versionPattern = Regex("[0-9]{1,9}([.][0-9]{1,9}){1,3}")

    val installedLabel get() = BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")"

    @kotlinx.serialization.Serializable
    data class Update(val version: String, val asset: ReleaseTransport.Release, val code: Int? = null,
                      val preview: Boolean = false, val notes: String = "") {
        val label get() = (if (code == null) version else "$version ($code)") + if (preview) " · Beta" else ""
        fun newerThan(name: String, installedCode: Int): Boolean {
            val current = name.removeSuffix("-debug")
            if (code != null && code <= installedCode) return false
            return newer(version, current) || (code != null && !newer(current, version))
        }
    }

    fun newer(remote: String, installed: String): Boolean {
        fun parts(value: String): List<Int> {
            require(versionPattern.matches(value))
            return value.split('.').map(String::toInt)
        }
        val a = parts(remote)
        val b = parts(installed)
        for (i in 0..3) {
            val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (diff != 0) return diff > 0
        }
        return false
    }

    internal fun summary(body: String, version: String, code: Int?): String {
        val lines = body.lines()
        val heading = if (code == null) -1 else lines.indexOfFirst {
            it.trim().matches(Regex("""#{1,6}\s+${Regex.escape(version)}\s+更新\s*[（(]$code[）)]\s*"""))
        }
        return lines.drop(heading + 1).asSequence().map(String::trim)
            .dropWhile { it.isBlank() || (heading < 0 && it.startsWith('#')) || it.startsWith("versionCode") }
            .takeWhile { !it.startsWith('#') && !it.startsWith("APP SHA") && !it.startsWith("APK SHA") && it != "---" }
            .filterNot { it.isBlank() || it.startsWith("versionCode") || it.startsWith("https://") }
            .map { it.replace(Regex("""\[([^]]+)]\(https?://[^)]+\)"""), "$1").replace("**", "") }
            .joinToString("\n").take(600).dropLastWhile { it.isHighSurrogate() }
    }

    fun parse(body: String): Update = parse(ReleaseTransport.metadata(body))

    /** Recheck persisted download metadata against the same rules as fresh releases. */
    internal fun validAsset(update: Update): Boolean {
        val asset = update.asset
        val version = update.version
        val code = update.code
        val stable = "v$version"
        val tags = buildList {
            if (!update.preview) add(stable)
            if (code != null && code > 0) add("$stable-$code")
        }
        return versionPattern.matches(version) && asset.name == "Seesea-$version-arm64-v8a.apk" &&
            asset.size in 1L..2147483648L && asset.sha256.matches(Regex("[0-9a-f]{64}")) &&
            tags.any { asset.original == "https://github.com/$REPO/releases/download/$it/${asset.name}" }
    }

    private fun parse(data: ReleaseTransport.Metadata): Update {
        require(!data.draft)
        val tag = data.tag_name
        val version = tag.removePrefix("v").substringBefore('-')
        require(versionPattern.matches(version))
        val tagged = if (tag == "v$version") null else {
            val n = tag.substringAfterLast('-').toInt()
            require(n > 0 && tag == "v$version-$n")
            n
        }
        require(!data.prerelease || tagged != null)
        // Existing stable tags have a changelog heading. Future ones use versionCode.
        val body = data.body.orEmpty()
        val marker = Regex("""(?m)^versionCode\s*[:=]\s*(\d+)\s*$""").find(body)
        val heading = Regex("""(?m)^#{1,6}\s+""" + Regex.escape(version) + """\s+更新\s*[（(](\d+)[）)]""").find(body)
        val declared = (marker ?: heading)?.let { it.groupValues[1].toInt().also { code -> require(code > 0) } }
        require(tagged == null || marker == null || tagged == declared)
        val code = tagged ?: declared
        val name = "Seesea-$version-arm64-v8a.apk"
        val url = "https://github.com/$REPO/releases/download/$tag/$name"
        val asset = requireNotNull(data.assets.singleOrNull { it.name == name })
        require(asset.state == "uploaded" && asset.browser_download_url == url)
        val hash = requireNotNull(asset.digest)
        require(hash.startsWith("sha256:"))
        return Update(version, ReleaseTransport.Release(name, asset.size, hash.substringAfter(':'), url), code, data.prerelease,
            summary(body, version, code)).also { require(validAsset(it)) }
    }

    internal fun select(body: String): Update {
        val releases = ReleaseTransport.releases(body).mapNotNull {
            try { parse(it) } catch (_: IllegalArgumentException) { null }
        }
        return requireNotNull(releases.maxWithOrNull { a, b ->
            when {
                newer(a.version, b.version) -> 1
                newer(b.version, a.version) -> -1
                a.code != b.code -> (a.code ?: 0).compareTo(b.code ?: 0)
                else -> b.preview.compareTo(a.preview)
            }
        })
    }

    internal fun migration(body: String): Update = parse(body).also {
        require(it.version == "0.72" && it.code == 1432 && !it.preview && it.notes.isNotBlank())
    }

    @kotlinx.serialization.Serializable
    private data class Announcement(val generatedAt: Long, val release: ReleaseTransport.Metadata)

    internal fun announcement(payload: String, now: Long): Update {
        val signed = Json.decodeFromString<Announcement>(payload)
        // A stale site deployment must not permanently suppress discovery on GitHub.
        require(signed.generatedAt in (now - 30L * 86_400_000L)..(now + 86_400_000L))
        return parse(signed.release).also {
            require(it.code != null && !it.preview && it.notes.isNotBlank())
            require(signed.release.assets.size == 1)
        }
    }

    suspend fun latest(): Update = discover(BuildConfig.APPLICATION_ID == BRIDGE,
        BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, ReleaseTransport::lookup)

    internal suspend fun discover(bridge: Boolean, installed: String, installedCode: Int,
                                  lookup: suspend (String) -> String): Update {
        if (!bridge) {
            try {
                val payload = SignedMetadata.verify(lookup(COMPACT), SignedMetadata.RELEASE, SIGNER)
                val update = announcement(payload, System.currentTimeMillis())
                if (update.newerThan(installed, installedCode)) return update
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
            } catch (_: IllegalArgumentException) {
                currentCoroutineContext().ensureActive()
            } catch (_: GeneralSecurityException) {
                currentCoroutineContext().ensureActive()
            }
        }
        // Keep preview discovery, but never depend on a long release history. Mirrors
        // repeat the same oversized response, so retry a single stable object instead.
        var recent = !bridge
        for (base in listOf(API, "https://gh-proxy.org/$API", "https://gh-proxy.com/$API")) {
            try {
                if (bridge) return migration(lookup("$base/tags/v0.72"))
                if (recent) {
                    val candidate = try {
                        select(lookup("$base?per_page=3"))
                    } catch (_: ReleasePayload.Oversized) {
                        null
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                    // A recent batch of maintenance releases can be older than the
                    // installed version. In that case ask GitHub for Latest explicitly.
                    if (candidate != null && (candidate.newerThan(installed, installedCode) ||
                        (candidate.version == installed.removeSuffix("-debug") &&
                            (candidate.code == null || candidate.code == installedCode)))) return candidate
                    currentCoroutineContext().ensureActive()
                    recent = false
                }
                return parse(lookup("$base/latest")).also { require(!it.preview) }
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
            } catch (_: IllegalArgumentException) {
                currentCoroutineContext().ensureActive()
            }
        }
        throw IOException("Release metadata unavailable")
    }

    @Suppress("DEPRECATION")
    fun verify(context: Context, file: File, update: Update) {
        val pm = context.packageManager
        val modern = Build.VERSION.SDK_INT >= 28
        val flags = if (modern) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        fun PackageInfo.certificate(): String {
            val signers = if (modern) signingInfo?.apkContentsSigners else signatures
            val signer = requireNotNull(signers?.singleOrNull())
            return MessageDigest.getInstance("SHA-256").digest(signer.toByteArray()).joinToString("") { "%02x".format(it) }
        }
        val info = requireNotNull(pm.getPackageArchiveInfo(file.absolutePath, flags))
        require(info.packageName == PACKAGE && info.versionName == update.version && info.certificate() == SIGNER)
        require(update.code == null || info.versionCode == update.code)
        if (context.packageName == PACKAGE || context.packageName == BRIDGE) {
            require(pm.getPackageInfo(context.packageName, flags).certificate() == SIGNER)
            require(info.versionCode > BuildConfig.VERSION_CODE)
        }
    }
}
