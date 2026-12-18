package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.ui.main.settings.DictionaryDownloadFailures
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class DictionaryDownloadFailuresTest {
    @Test fun networkAndIntegrityErrorsStayDistinct() {
        assertEquals(DictionaryDownloadFailures.Kind.HOST, DictionaryDownloadFailures.classify(UnknownHostException("offline")).kind)
        assertEquals(DictionaryDownloadFailures.Kind.TIMEOUT, DictionaryDownloadFailures.classify(SocketTimeoutException()).kind)
        assertEquals(DictionaryDownloadFailures.Kind.SSL, DictionaryDownloadFailures.classify(SSLHandshakeException("bad cert")).kind)
        assertEquals(DictionaryDownloadFailures.Kind.HTTP_404, DictionaryDownloadFailures.classify(IOException("Model server HTTP 404")).kind)
        assertEquals(DictionaryDownloadFailures.Kind.CHECKSUM, DictionaryDownloadFailures.classify(IOException("SHA-256 validation failed")).kind)
        assertEquals(DictionaryDownloadFailures.Kind.HOST, DictionaryDownloadFailures.classify(IOException("outer", UnknownHostException("offline"))).kind)
    }

    @Test fun httpStatusCodeIsPreserved() {
        val unavailable = DictionaryDownloadFailures.classify(IOException("server HTTP 503"))
        assertEquals(DictionaryDownloadFailures.Kind.HTTP_5XX, unavailable.kind)
        assertEquals(503, unavailable.code ?: 0)
        val unexpected = DictionaryDownloadFailures.classify(IOException("HTTP 418"))
        assertEquals(DictionaryDownloadFailures.Kind.HTTP_OTHER, unexpected.kind)
        assertEquals(418, unexpected.code ?: 0)
    }
}
