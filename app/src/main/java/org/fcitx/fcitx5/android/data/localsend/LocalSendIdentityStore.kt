// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import java.io.File
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/**
 * Keeps the LocalSend self-signed identity on disk so the announced fingerprint stays stable
 * across restarts (peers remember devices by fingerprint).
 */
class LocalSendIdentityStore(private val dir: File) {

    fun loadOrCreate(commonName: String): SelfSignedCertificate.Identity {
        read(commonName)?.let { return it }
        val created = SelfSignedCertificate.generate(commonName)
        write(created)
        return created
    }

    private fun read(commonName: String): SelfSignedCertificate.Identity? = runCatching {
        val certificate = File(dir, CERT_FILE).inputStream().use { input ->
            CertificateFactory.getInstance("X.509").generateCertificate(input) as X509Certificate
        }
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            File(dir, KEYSTORE_FILE).inputStream().use { load(it, PASSWORD) }
        }
        val key = keyStore.getKey(ALIAS, PASSWORD) as java.security.PrivateKey
        val pair = java.security.KeyPair(certificate.publicKey, key)
        SelfSignedCertificate.Identity(pair, certificate)
    }.getOrNull()?.takeIf { it.certificate.subjectX500Principal.name.contains(commonName) }

    private fun write(identity: SelfSignedCertificate.Identity) {
        dir.mkdirs()
        val keyStore = identity.keyStore(PASSWORD)
        File(dir, KEYSTORE_FILE).outputStream().use { keyStore.store(it, PASSWORD) }
        File(dir, CERT_FILE).writeBytes(identity.certificate.encoded)
    }

    private companion object {
        val PASSWORD = CharArray(0)
        const val ALIAS = "localsend"
        const val KEYSTORE_FILE = "localsend.p12"
        const val CERT_FILE = "localsend.cer"
    }
}
