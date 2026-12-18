// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import android.widget.Toast
import androidx.fragment.app.Fragment
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.localsend.LocalSendSender
import org.fcitx.fcitx5.android.ui.common.glassDialogBuilder

internal fun Fragment.showLocalSendClipboardFeedback(result: Result<Unit>) {
    val ctx = context?.takeIf { view != null } ?: return
    result.fold(
        onSuccess = { Toast.makeText(ctx, R.string.i18n_link_clipboard_sent, Toast.LENGTH_SHORT).show() },
        onFailure = { showLocalSendFailure(ctx, transferFailureDetail(ctx, it)) },
    )
}

internal fun Fragment.showLocalSendFileFeedback(result: LocalSendSender.Result?) {
    val ctx = context?.takeIf { view != null } ?: return
    when {
        result == null -> showLocalSendFailure(ctx, ctx.getString(R.string.i18n_link_send_no_files))
        result.cancelled -> Unit
        result.failed == 0 && result.sent > 0 ->
            Toast.makeText(ctx, ctx.getString(R.string.i18n_link_send_done, result.sent), Toast.LENGTH_SHORT).show()
        result.sent > 0 -> {
            val counts = ctx.getString(R.string.i18n_link_send_partial, result.sent, result.failed)
            showLocalSendFailure(ctx, "$counts\n\n${transferFailureDetail(ctx, result.failure)}")
        }
        else -> showLocalSendFailure(ctx, transferFailureDetail(ctx, result.failure))
    }
}

private fun showLocalSendFailure(context: Context, detail: String) {
    glassDialogBuilder(context)
        .setTitle(R.string.i18n_link_transfer_failure_title)
        .setMessage(detail)
        .setPositiveButton(android.R.string.ok, null)
        .show()
}

private fun transferFailureDetail(context: Context, error: Throwable?): String {
    if (error == null) return context.getString(R.string.i18n_link_send_rejected)
    val causes = generateSequence(error) { it.cause }.take(8).toList()
    val detail = causes.mapNotNull { it.message?.takeIf(String::isNotBlank) }.distinct().joinToString("\n")
    val signals = detail.lowercase()
    // One approval covers the whole batch. Never echo the same HTTP error for every file.
    if ("http 408" in signals) return context.getString(R.string.nearby_confirm_timeout)
    if ("http 409" in signals) return context.getString(R.string.nearby_confirm_busy)
    if ("http 403" in signals) return context.getString(R.string.nearby_confirm_declined)
    val explanation = when {
        "fingerprint mismatch" in signals || "expected fingerprint" in signals ->
            R.string.i18n_link_failure_fingerprint
        "certificate_required" in signals || "certificate required" in signals ||
            "certificate_unknown" in signals || "unknown_ca" in signals || "bad_certificate" in signals ->
            R.string.i18n_link_failure_certificate
        "http 413" in signals -> R.string.i18n_link_failure_size
        causes.any { it is javax.net.ssl.SSLException } -> R.string.i18n_link_failure_tls
        causes.any { it is java.net.SocketTimeoutException || it is java.net.ConnectException ||
            it is java.net.UnknownHostException || it is java.net.NoRouteToHostException } ->
            R.string.i18n_link_failure_unreachable
        else -> null
    }?.let { context.getString(it) }
    return listOfNotNull(explanation, detail.ifBlank { null }).joinToString("\n\n")
        .ifBlank { context.getString(R.string.i18n_link_send_rejected) }
}
