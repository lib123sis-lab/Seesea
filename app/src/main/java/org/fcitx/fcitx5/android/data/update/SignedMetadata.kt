// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.update

import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Plans and release announcements share the APK's certificate, with distinct signed prefixes. */
internal object SignedMetadata {
    const val PLAN = "Seesea-update-v1\n"
    const val RELEASE = "Seesea-release-v1\n"

    @OptIn(ExperimentalEncodingApi::class)
    fun verify(text: String, prefix: String, certificateSha256: String): String {
        val fields = text.split('\n', limit = 3)
        require(fields.size == 3 && fields[2].isNotEmpty())
        val der = Base64.decode(fields[0])
        require(UpdatePlan.hex(MessageDigest.getInstance("SHA-256").digest(der)) == certificateSha256)
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream())
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(cert)
        verifier.update((prefix + fields[2]).toByteArray())
        require(verifier.verify(Base64.decode(fields[1])))
        return fields[2]
    }
}
