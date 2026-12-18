// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.localsend

/** Minimal HTTP/1.1 request line + header parsing for the LocalSend endpoint. */
object LocalSendHttpParser {

    data class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val contentLength: Long
    ) {
        fun header(name: String): String? = headers[name.lowercase(java.util.Locale.ROOT)]
        fun parameter(name: String): String? = query[name]
    }

    /** Parses the request line and headers; body bytes are read separately by the caller. */
    fun parseHead(head: String): Request? {
        val lines = head.split("\r\n", "\n")
        if (lines.isEmpty()) return null
        val requestLine = lines.first().trim().split(' ')
        if (requestLine.size < 3) return null
        val method = requestLine[0].uppercase(java.util.Locale.ROOT)
        val target = requestLine[1]
        val question = target.indexOf('?')
        val path = if (question >= 0) target.substring(0, question) else target
        val query = if (question >= 0) parseQuery(target.substring(question + 1)) else emptyMap()
        val headers = LinkedHashMap<String, String>()
        lines.drop(1).forEach { line ->
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).trim().lowercase(java.util.Locale.ROOT)] =
                line.substring(colon + 1).trim()
        }
        if (!path.startsWith("/")) return null
        return Request(method, path, query, headers, headers["content-length"]?.toLongOrNull() ?: 0L)
    }

    private fun parseQuery(text: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        text.split('&').forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) map[urlDecode(pair.substring(0, eq))] = urlDecode(pair.substring(eq + 1))
        }
        return map
    }

    private fun urlDecode(text: String): String =
        runCatching { java.net.URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
}
