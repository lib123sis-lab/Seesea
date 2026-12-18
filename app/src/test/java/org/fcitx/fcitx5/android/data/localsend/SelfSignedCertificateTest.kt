// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfSignedCertificateTest {

    @Test
    fun generatesParseableCertificate() {
        val identity = SelfSignedCertificate.generate("penguin-test")
        assertNotNull(identity.certificate)
        assertTrue(identity.certificate.subjectX500Principal.name.contains("penguin-test"))
        assertEquals(64, identity.fingerprint.length)
        assertEquals(LocalSendFingerprint.ofCertificate(identity.certificate), identity.fingerprint)
    }

    @Test
    fun keyStoreContainsKeyAndCertificate() {
        val identity = SelfSignedCertificate.generate("penguin-test")
        val store = identity.keyStore(CharArray(0))
        assertTrue(store.isKeyEntry("localsend"))
        assertNotNull(store.getCertificate("localsend"))
    }

    @Test
    fun differentInstancesHaveDifferentFingerprints() {
        val first = SelfSignedCertificate.generate("a")
        val second = SelfSignedCertificate.generate("b")
        assertTrue(first.fingerprint != second.fingerprint)
    }
}
