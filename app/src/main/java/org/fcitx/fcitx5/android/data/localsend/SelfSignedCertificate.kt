// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date

/**
 * Creates a throwaway self-signed certificate for the LocalSend HTTPS endpoint.
 *
 * LocalSend peers authenticate each other by the SHA-256 fingerprint of this certificate, so the
 * certificate only has to be stable for the lifetime of the install, not trusted by any CA.
 */
object SelfSignedCertificate {

    data class Identity(val keyPair: KeyPair, val certificate: X509Certificate) {
        val fingerprint: String get() = LocalSendFingerprint.ofCertificate(certificate)

        fun keyStore(password: CharArray): KeyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, password)
            setKeyEntry("localsend", keyPair.private, password, arrayOf(certificate))
        }
    }

    fun generate(commonName: String, days: Int = 3650): Identity {
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048, SecureRandom())
        val keyPair = generator.generateKeyPair()
        val notBefore = Date(System.currentTimeMillis() - 86_400_000L)
        val notAfter = Date(System.currentTimeMillis() + days * 86_400_000L)
        val der = buildCertificate(keyPair, commonName, notBefore, notAfter)
        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(der)) as X509Certificate
        return Identity(keyPair, certificate)
    }

    private fun buildCertificate(keyPair: KeyPair, commonName: String, notBefore: Date, notAfter: Date): ByteArray {
        val signatureAlgorithm = Der.sequence(
            Der.oid(OID_SHA256_WITH_RSA),
            Der.nullValue()
        )
        val name = Der.sequence(
            Der.set(
                Der.sequence(
                    Der.oid(OID_COMMON_NAME),
                    Der.utf8String(commonName)
                )
            )
        )
        val tbs = Der.sequence(
            Der.explicit(0, Der.integer(BigInteger.valueOf(2))),
            Der.integer(BigInteger(64, SecureRandom()).abs().max(BigInteger.ONE)),
            signatureAlgorithm,
            name,
            Der.sequence(Der.utcTime(notBefore), Der.utcTime(notAfter)),
            name,
            keyPair.public.encoded
        )
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(keyPair.private)
            update(tbs)
            sign()
        }
        return Der.sequence(tbs, signatureAlgorithm, Der.bitString(signature))
    }

    private const val OID_SHA256_WITH_RSA = "1.2.840.113549.1.1.11"
    private const val OID_COMMON_NAME = "2.5.4.3"

    private object Der {
        fun sequence(vararg parts: ByteArray): ByteArray = tagged(0x30, parts)
        fun set(vararg parts: ByteArray): ByteArray = tagged(0x31, parts)
        fun explicit(tag: Int, content: ByteArray): ByteArray = tagged(0xA0 + tag, arrayOf(content))
        fun nullValue(): ByteArray = tagged(0x05, emptyArray())

        fun integer(value: BigInteger): ByteArray = tagged(0x02, arrayOf(value.toByteArray()))

        fun oid(text: String): ByteArray {
            val parts = text.split('.').map { it.toLong() }
            val out = ArrayList<Byte>()
            out.add((parts[0] * 40 + parts[1]).toByte())
            parts.drop(2).forEach { part ->
                var value = part
                val stack = ArrayList<Byte>()
                do {
                    stack.add(0, (value and 0x7F).toByte())
                    value = value shr 7
                } while (value > 0)
                for (index in stack.indices) {
                    val byte = stack[index].toInt()
                    out.add(if (index < stack.size - 1) (byte or 0x80).toByte() else byte.toByte())
                }
            }
            return tagged(0x06, arrayOf(out.toByteArray()))
        }

        fun utf8String(text: String): ByteArray = tagged(0x0C, arrayOf(text.toByteArray(Charsets.UTF_8)))

        fun bitString(content: ByteArray): ByteArray =
            tagged(0x03, arrayOf(byteArrayOf(0), content))

        fun utcTime(date: Date): ByteArray {
            val text = java.text.SimpleDateFormat("yyMMddHHmmss'Z'", java.util.Locale.US).run {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
                format(date)
            }
            return tagged(0x17, arrayOf(text.toByteArray(Charsets.US_ASCII)))
        }

        fun tagged(tag: Int, parts: Array<out ByteArray>): ByteArray {
            val content = parts.fold(ByteArray(0)) { acc, part -> acc + part }
            return byteArrayOf(tag.toByte()) + length(content.size) + content
        }

        fun length(size: Int): ByteArray = when {
            size < 0x80 -> byteArrayOf(size.toByte())
            size < 0x100 -> byteArrayOf(0x81.toByte(), size.toByte())
            size < 0x10000 -> byteArrayOf(0x82.toByte(), (size shr 8).toByte(), size.toByte())
            else -> byteArrayOf(0x83.toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte())
        }
    }
}
