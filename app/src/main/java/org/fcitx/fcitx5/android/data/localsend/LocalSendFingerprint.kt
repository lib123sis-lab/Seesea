// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Locale

/** LocalSend identifies peers by the SHA-256 of their self-signed certificate (DER). */
object LocalSendFingerprint {
    fun ofCertificate(certificate: X509Certificate): String =
        hex(MessageDigest.getInstance("SHA-256").digest(certificate.encoded))

    fun ofDer(der: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(der))

    fun generate(): String {
        val bytes = ByteArray(32)
        java.security.SecureRandom().nextBytes(bytes)
        return hex(bytes)
    }

    fun hex(bytes: ByteArray): String {
        val builder = StringBuilder(bytes.size * 2)
        for (byte in bytes) builder.append(String.format(Locale.ROOT, "%02x", byte.toInt() and 0xFF))
        return builder.toString()
    }

    fun matches(expected: String, certificate: X509Certificate): Boolean =
        expected.isNotBlank() && expected.equals(ofCertificate(certificate), ignoreCase = true)

    fun certificateFrom(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
}
