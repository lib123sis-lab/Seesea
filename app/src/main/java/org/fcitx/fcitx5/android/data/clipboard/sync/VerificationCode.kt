// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard.sync

/** A local hint for a user-triggered action, never an automatic-sync filter or a validity guarantee. */
object VerificationCode {
    private val code=Regex("[0-9]{4,8}")
    private val labels="(?:验证码|校验码|动态码|短信码|verification\\s+code|one[ -]time(?:\\s+(?:code|password))?|\\bOTP\\b|\\bcode\\b)"
    private val forward=Regex("$labels[^A-Za-z0-9]{0,16}([0-9]{4,8})(?![0-9])",RegexOption.IGNORE_CASE)
    private val reverse=Regex("(?<![0-9])([0-9]{4,8})(?![0-9])[^A-Za-z0-9]{0,16}(?:验证码|校验码|动态码|短信码)")
    private val localLabels="(?:验证码|校验码|动态码|短信码|驗證碼|驗証碼|校驗碼|動態碼|簡訊碼|verification\\s+code|one[ -]time\\s+(?:code|password)|\\bOTP\\b)"
    private val localForward=Regex("$localLabels[^A-Za-z0-9]{0,16}([0-9]{4,8})(?![0-9])",RegexOption.IGNORE_CASE)
    private val localReverse=Regex("(?<![0-9])([0-9]{4,8})(?![0-9])[^A-Za-z0-9]{0,16}(?:验证码|校验码|动态码|短信码|驗證碼|驗証碼|校驗碼|動態碼|簡訊碼)")
    fun isCode(text: String)=code.matches(text)
    fun extract(text: String): String? {
        if(text.length>4096) return null
        val trimmed=text.trim()
        if(isCode(trimmed)) return trimmed
        val values=(forward.findAll(text)+reverse.findAll(text)).map {it.groupValues[1]}.toSet()
        return values.singleOrNull()
    }

    /** Local fill needs an explicit verification label; naked numbers and generic codes are not enough. */
    fun extractForLocalFill(text: String): String? {
        if (text.length > 4096) return null
        return (localForward.findAll(text) + localReverse.findAll(text))
            .map { it.groupValues[1] }.toSet().singleOrNull()
    }
}
