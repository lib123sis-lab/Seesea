/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R

/**
 * Missing voice pack: the model files are not on disk (or were not prepared yet).
 *
 * A dedicated type keeps the failure panel from guessing by matching localized exception
 * messages; [VoiceFailurePlan] still recognises the legacy `IllegalStateException` wording so a
 * recognizer built by an older caller follows the same path.
 */
internal class VoiceModelMissingException(message: String) : IllegalStateException(message)

/** The three recoverable voice-panel failure classes. */
internal enum class VoiceFailureKind { PERMISSION, MODEL_MISSING, ENGINE }

/**
 * Pure mapping from a caught throwable to the failure line and its single recovery action.
 *
 * Kept out of [VoiceWindow] (and free of Android behaviour) so the classification is unit
 * testable; the window only owns strings and click actions.
 */
internal object VoiceFailurePlan {

    /** Legacy messages thrown by recognizer builders and engines before the typed exception. */
    private val MODEL_MISSING_MARKERS = listOf("未下载", "尚未准备", "未准备")

    fun kindOf(error: Throwable?): VoiceFailureKind = when {
        error is SecurityException -> VoiceFailureKind.PERMISSION
        error is VoiceModelMissingException -> VoiceFailureKind.MODEL_MISSING
        error is IllegalStateException &&
            MODEL_MISSING_MARKERS.any { marker -> error.message.orEmpty().contains(marker) } ->
            VoiceFailureKind.MODEL_MISSING
        else -> VoiceFailureKind.ENGINE
    }

    @StringRes
    fun messageRes(kind: VoiceFailureKind): Int = when (kind) {
        VoiceFailureKind.PERMISSION -> R.string.i18n_input_voice_fail_permission
        VoiceFailureKind.MODEL_MISSING -> R.string.i18n_input_voice_fail_model
        VoiceFailureKind.ENGINE -> R.string.i18n_input_voice_fail_engine
    }

    @StringRes
    fun actionRes(kind: VoiceFailureKind): Int = when (kind) {
        VoiceFailureKind.PERMISSION -> R.string.i18n_input_voice_action_permission
        VoiceFailureKind.MODEL_MISSING -> R.string.i18n_input_voice_action_model
        VoiceFailureKind.ENGINE -> R.string.i18n_input_voice_retry
    }
}
