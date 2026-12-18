/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import org.fcitx.fcitx5.android.R
import java.io.FileNotFoundException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** User-facing diagnostics only: never disables HTTPS, signature, size or SHA-256 checks. */
internal object DictionaryDownloadFailures {
    /** Pure classification, kept free of Android types so JVM tests can cover every stage. */
    internal enum class Kind {
        SECURITY, HOST, TIMEOUT, CONNECT, SSL, PERMISSION, FILE_MISSING,
        HTTP_403, HTTP_404, HTTP_429, HTTP_5XX, HTTP_OTHER, CHECKSUM, STORAGE, GENERIC,
    }

    internal data class Failure(val kind: Kind, val code: Int? = null)

    private val httpCode = Regex("HTTP\\s+(\\d{3})")

    internal fun classify(error: Throwable): Failure {
        var current: Throwable? = error
        repeat(5) {
            val problem = current ?: return@repeat
            val message = problem.message.orEmpty()
            when (problem) {
                is SecurityException -> return Failure(Kind.SECURITY)
                is UnknownHostException -> return Failure(Kind.HOST)
                is SocketTimeoutException -> return Failure(Kind.TIMEOUT)
                is ConnectException -> return Failure(Kind.CONNECT)
                is SSLException -> return Failure(Kind.SSL)
                is SocketException -> if (message.contains("permission", true))
                    return Failure(Kind.PERMISSION)
                is FileNotFoundException -> return Failure(Kind.FILE_MISSING)
            }
            val code = httpCode.find(message)?.groupValues?.get(1)?.toIntOrNull()
            if (code != null) return Failure(
                when (code) {
                    403 -> Kind.HTTP_403
                    404 -> Kind.HTTP_404
                    429 -> Kind.HTTP_429
                    in 500..599 -> Kind.HTTP_5XX
                    else -> Kind.HTTP_OTHER
                },
                code,
            )
            if (message.contains("SHA-256", true) || message.contains("checksum", true)) {
                return Failure(Kind.CHECKSUM)
            }
            if (message.contains("storage", true) || message.contains("space", true)) {
                return Failure(Kind.STORAGE)
            }
            current = problem.cause
        }
        return Failure(Kind.GENERIC)
    }

    fun explain(context: Context, error: Throwable): String {
        val failure = classify(error)
        return when (failure.kind) {
            Kind.SECURITY -> context.getString(R.string.i18n_dict_err_security)
            Kind.HOST -> context.getString(R.string.i18n_dict_err_host)
            Kind.TIMEOUT -> context.getString(R.string.i18n_dict_err_timeout)
            Kind.CONNECT -> context.getString(R.string.i18n_dict_err_connect)
            Kind.SSL -> context.getString(R.string.i18n_dict_err_ssl)
            Kind.PERMISSION -> context.getString(R.string.i18n_dict_err_permission)
            Kind.FILE_MISSING -> context.getString(R.string.i18n_dict_err_file_missing)
            Kind.HTTP_403 -> context.getString(R.string.i18n_dict_err_http_403)
            Kind.HTTP_404 -> context.getString(R.string.i18n_dict_err_http_404)
            Kind.HTTP_429 -> context.getString(R.string.i18n_dict_err_http_429)
            Kind.HTTP_5XX -> context.getString(R.string.i18n_dict_err_http_5xx, failure.code ?: 0)
            Kind.HTTP_OTHER -> context.getString(R.string.i18n_dict_err_http, failure.code ?: 0)
            Kind.CHECKSUM -> context.getString(R.string.i18n_dict_err_checksum)
            Kind.STORAGE -> context.getString(R.string.i18n_dict_err_storage)
            Kind.GENERIC -> context.getString(R.string.i18n_dict_err_generic)
        }
    }
}
