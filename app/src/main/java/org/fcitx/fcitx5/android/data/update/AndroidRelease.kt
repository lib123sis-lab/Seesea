// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.fcitx.fcitx5.android.BuildConfig

internal object AndroidRelease {
    const val PACKAGE = "org.fcitx.fcitx5.android"
    private const val SIGNER = "fa7523ce6804df3d308df77a675a01281d4bebb948000d2bfb84ae4d1c04f643"
    private const val REPO = "lib123sis-lab/Seesea"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private val versionPattern = Regex("[0-9]{1,9}([.][0-9]{1,9}){1,3}")

    data class Update(val version: String, val asset: ReleaseTransport.Release)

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

    fun parse(body: String): Update {
        val data = ReleaseTransport.metadata(body)
        val version = data.tag_name.removePrefix("v")
        require(!data.draft && !data.prerelease && data.tag_name == "v$version" && versionPattern.matches(version))
        val name = "Seesea-$version-arm64-v8a.apk"
        val url = "https://github.com/$REPO/releases/download/v$version/$name"
        val asset = data.assets.single { it.name == name }
        require(asset.state == "uploaded" && asset.browser_download_url == url && asset.size in 1L..2147483648L)
        val hash = requireNotNull(asset.digest)
        require(hash.matches(Regex("sha256:[0-9a-f]{64}")))
        return Update(version, ReleaseTransport.Release(name, asset.size, hash.substringAfter(':'), url))
    }

    suspend fun latest(): Update {
        for (url in listOf(API, "https://gh-proxy.org/$API", "https://gh-proxy.com/$API")) {
            try {
                return parse(ReleaseTransport.lookup(url))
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
        if (context.packageName == PACKAGE) {
            require(pm.getPackageInfo(PACKAGE, flags).certificate() == SIGNER)
            require(info.versionCode > BuildConfig.VERSION_CODE)
        }
    }
}
