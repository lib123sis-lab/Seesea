// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalSendHttpParserTest {

    @Test
    fun parsesRequestLineAndHeaders() {
        val request = LocalSendHttpParser.parseHead(
            "POST /api/localsend/v2/upload?sessionId=s1&fileId=f1&token=t1 HTTP/1.1\r\n" +
                "Content-Type: application/octet-stream\r\nContent-Length: 1234\r\n\r\n"
        )
        requireNotNull(request)
        assertEquals("POST", request.method)
        assertEquals("/api/localsend/v2/upload", request.path)
        assertEquals("s1", request.parameter("sessionId"))
        assertEquals("f1", request.parameter("fileId"))
        assertEquals(1234L, request.contentLength)
        assertEquals("application/octet-stream", request.header("content-type"))
    }

    @Test
    fun rejectsMalformedRequestLine() {
        assertNull(LocalSendHttpParser.parseHead("GET\r\n\r\n"))
        assertNull(LocalSendHttpParser.parseHead("GET http://x/ HTTP/1.1\r\n\r\n"))
    }

    @Test
    fun decodesQueryValues() {
        val request = LocalSendHttpParser.parseHead(
            "GET /api/localsend/v2/info?alias=%E4%BC%81%E9%B9%85 HTTP/1.1\r\n\r\n"
        )
        assertEquals("企鹅", request?.parameter("alias"))
    }
}
