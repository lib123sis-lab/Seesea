// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.util.zip.GZIPInputStream
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class UpdatePlan(
    val target: String,
    val size: Long,
    val hashes: List<String>,
    val routes: List<String>,
    val deltas: List<Delta> = emptyList()
) {
    @Serializable
    data class Delta(val base: String, val baseSize: Long, val sha: String, val size: Long, val hashes: List<String>) {
        fun asset(full: ReleaseTransport.Release): ReleaseTransport.Release {
            val name = "Seesea-$base-$sha.delta"
            return ReleaseTransport.Release(name, size, sha, full.original.substringBeforeLast('/') + "/" + name)
        }
    }

    companion object {
        const val UNIT = 1048576
        private val digest = Regex("[0-9a-f]{64}")
        private fun valid(hashes: List<String>, size: Long) =
            hashes.size.toLong() == (size + UNIT - 1) / UNIT && hashes.all(digest::matches)

        @OptIn(ExperimentalEncodingApi::class)
        fun parse(text: String, asset: ReleaseTransport.Release): UpdatePlan {
            val fields = text.split('\n', limit = 3)
            val der = Base64.decode(fields[0])
            require(hex(MessageDigest.getInstance("SHA-256").digest(der)) == AndroidRelease.SIGNER)
            val cert = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream())
            val signed = Signature.getInstance("SHA256withRSA")
            signed.initVerify(cert)
            signed.update(("Seesea-update-v1\n" + fields[2]).toByteArray())
            require(signed.verify(Base64.decode(fields[1])))
            return Json.decodeFromString<UpdatePlan>(fields[2]).also { p ->
                require(p.target == asset.sha256 && p.size == asset.size && valid(p.hashes, p.size))
                require(p.routes.size <= 12 && p.routes.all { it.matches(Regex("https://[a-z0-9.-]+/[a-zA-Z0-9_./-]*")) })
                require(p.deltas.size <= 8 && p.deltas.all {
                    digest.matches(it.base) && digest.matches(it.sha) && it.size in 1 until p.size &&
                        it.baseSize > 0 && valid(it.hashes, it.size)
                })
            }
        }

        suspend fun lookup(asset: ReleaseTransport.Release): UpdatePlan? {
            val key = asset.sha256 + ".plan"
            val url = asset.original.substringBeforeLast('/') + "/" + key
            for (address in listOf("https://lib123sis-lab.github.io/Seesea/updates/$key", url, "https://gh-proxy.org/$url")) {
                try { return parse(ReleaseTransport.lookup(address), asset) }
                catch (_: Exception) { currentCoroutineContext().ensureActive() }
            }
            return null
        }

        fun hex(value: ByteArray) = value.joinToString("") { "%02x".format(it) }
        suspend fun fileHash(file: File): String = streamHash(file.inputStream())

        suspend fun streamHash(stream: InputStream): String {
            val hash = MessageDigest.getInstance("SHA-256")
            stream.buffered().use { input ->
                val buffer = ByteArray(131072)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    hash.update(buffer, 0, n)
                }
            }
            return hex(hash.digest())
        }

        // Records are big-endian: literal length, old APK offset and copy length, then literal bytes.
        suspend fun restore(base: File, patch: File, output: File, full: ReleaseTransport.Release) =
            patch.inputStream().use { restore(base, it, output, full) }

        suspend fun restore(base: File, patch: InputStream, output: File, full: ReleaseTransport.Release) {
            var complete = false
            try {
                RandomAccessFile(base, "r").use { old ->
                    DataInputStream(GZIPInputStream(patch.buffered())).use { input ->
                        require(input.readInt() == 0x53534431)
                        val count = input.readInt()
                        require(count in 1..100000)
                        val buffer = ByteArray(131072)
                        var remaining = full.size
                        output.outputStream().buffered().use { dest ->
                            repeat(count) {
                                var literal = input.readInt()
                                val offset = input.readLong()
                                var copy = input.readInt()
                                require(literal >= 0 && copy >= 0 && offset >= 0 && offset <= old.length() - copy)
                                remaining -= literal.toLong() + copy
                                require(remaining >= 0)
                                while (literal > 0) {
                                    currentCoroutineContext().ensureActive()
                                    val n = minOf(buffer.size, literal)
                                    input.readFully(buffer, 0, n)
                                    dest.write(buffer, 0, n)
                                    literal -= n
                                }
                                old.seek(offset)
                                while (copy > 0) {
                                    currentCoroutineContext().ensureActive()
                                    val n = minOf(buffer.size, copy)
                                    old.readFully(buffer, 0, n)
                                    dest.write(buffer, 0, n)
                                    copy -= n
                                }
                            }
                        }
                        require(remaining == 0L && input.read() == -1)
                    }
                }
                require(fileHash(output) == full.sha256)
                complete = true
            } finally {
                if (!complete) output.delete()
            }
        }
    }
}
