// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * 124: one application-level answer to “does this editor contain a secret?”.
 *
 * The scrollback shows several gates (keyboard selection, input mode, voice, translation,
 * handwriting) all asking [org.fcitx.fcitx5.android.input.handwriting.HandwritingWindow.isPassword].
 * Keeping the classification here makes the policy testable without an Activity and gives future
 * cloud-backed tools a single predicate instead of a new ad-hoc `inputType` check.
 */
object PasswordFieldPolicy {

    /** True for password fields where showing history, candidates or a cloud tool would leak input. */
    @JvmStatic
    fun isPassword(info: EditorInfo?): Boolean {
        // No editor info is treated as sensitive, matching the conservative behaviour of the
        // pre-existing handwriting gate.
        return isPasswordType(info?.inputType)
    }

    private fun isPasswordType(type: Int?): Boolean {
        type ?: return true
        val inputClass = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (inputClass) {
            InputType.TYPE_CLASS_NUMBER ->
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD

            InputType.TYPE_CLASS_TEXT ->
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD

            else -> false
        }
    }

    /** Do not learn without editor metadata or when the editor opts out. */
    @JvmStatic
    fun allowsLearning(type: Int?, imeOptions: Int): Boolean =
        !isPasswordType(type) && imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0

    @JvmStatic
    fun allowsLearning(info: EditorInfo?): Boolean = allowsLearning(info?.inputType, info?.imeOptions ?: 0)
    /**
     * Sensitive editors also include fields that are not classic passwords but must never be sent
     * to a remote model (currently the same set; kept separate so the policy can grow).
     */
    @JvmStatic
    fun isSensitive(info: EditorInfo?): Boolean = isPassword(info)

    /** Cloud/remote features are only allowed when the editor is not sensitive. */
    @JvmStatic
    fun allowsCloudTools(info: EditorInfo?): Boolean = !isSensitive(info)
}
