// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Size
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import splitties.dimensions.dp

@SuppressLint("RestrictedApi")
@RequiresApi(Build.VERSION_CODES.R)
internal fun android.content.Context.buildInlineSuggestionsRequest(): InlineSuggestionsRequest {
    val theme = ThemeManager.activeTheme
    val chipDrawable =
        if (theme.isDark) R.drawable.bkg_inline_suggestion_dark else R.drawable.bkg_inline_suggestion_light
    val chipBg = Icon.createWithResource(this, chipDrawable).setTint(theme.keyTextColor)
    val style = InlineSuggestionUi.newStyleBuilder()
        .setSingleIconChipStyle(
            ViewStyle.Builder()
                .setBackgroundColor(Color.TRANSPARENT)
                .setPadding(0, 0, 0, 0)
                .build()
        )
        .setChipStyle(
            ViewStyle.Builder()
                .setBackground(chipBg)
                .setPadding(dp(10), 0, dp(10), 0)
                .build()
        )
        .setTitleStyle(
            TextViewStyle.Builder()
                .setLayoutMargin(dp(4), 0, dp(4), 0)
                .setTextColor(theme.keyTextColor)
                .setTextSize(14f)
                .build()
        )
        .setSubtitleStyle(
            TextViewStyle.Builder()
                .setTextColor(theme.altKeyTextColor)
                .setTextSize(12f)
                .build()
        )
        .setStartIconStyle(
            ImageViewStyle.Builder()
                .setTintList(ColorStateList.valueOf(theme.altKeyTextColor))
                .build()
        )
        .setEndIconStyle(
            ImageViewStyle.Builder()
                .setTintList(ColorStateList.valueOf(theme.altKeyTextColor))
                .build()
        )
        .build()
    val styleBundle = UiVersions.newStylesBuilder()
        .addStyle(style)
        .build()
    val spec = InlinePresentationSpec
        .Builder(Size(0, 0), Size(Int.MAX_VALUE, Int.MAX_VALUE))
        .setStyle(styleBundle)
        .build()
    return InlineSuggestionsRequest.Builder(listOf(spec))
        .setMaxSuggestionCount(InlineSuggestionsRequest.SUGGESTION_COUNT_UNLIMITED)
        .build()
}
