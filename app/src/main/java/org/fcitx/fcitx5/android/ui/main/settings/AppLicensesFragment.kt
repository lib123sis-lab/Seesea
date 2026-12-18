/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.utils.addPreference

/**
 * Licenses of the models and data files bundled with the APK.
 *
 * The generic library list stays in [org.fcitx.fcitx5.android.ui.main.LicensesFragment];
 * this page covers the assets that list does not describe.
 */
class AppLicensesFragment : PaddingPreferenceFragment() {

    private data class Entry(
        @StringRes val title: Int,
        @StringRes val summary: Int,
        val asset: String?,
        @StringRes val note: Int,
        val url: String?
    )

    private val entries = listOf(
        Entry(R.string.photo_credits, R.string.theme, "theme/credits.txt",
            R.string.photo_credits, null),
        Entry(
            R.string.keyboard_font_wenkai,
            R.string.keyboard_font_ofl,
            "licenses/OFL-LXGW-WenKai.txt",
            R.string.keyboard_font_ofl,
            "https://github.com/lxgw/LxgwWenKai"
        ),
        Entry(
            R.string.keyboard_font_noto_serif,
            R.string.keyboard_font_ofl,
            "licenses/OFL-Noto-Serif-CJK.txt",
            R.string.keyboard_font_ofl,
            "https://github.com/notofonts/noto-cjk"
        ),
        Entry(
            R.string.i18n_license_sherpa_title,
            R.string.i18n_license_sherpa_summary,
            "licenses/APACHE-2.0.txt",
            R.string.i18n_license_sherpa_note,
            "https://github.com/k2-fsa/sherpa-onnx"
        ),
        Entry(
            R.string.i18n_license_paddle_title,
            R.string.i18n_license_paddle_summary,
            "licenses/APACHE-2.0.txt",
            R.string.i18n_license_paddle_note,
            "https://huggingface.co/PaddlePaddle/PP-OCRv5_mobile_rec_onnx"
        ),
        Entry(
            R.string.i18n_license_tegaki_title,
            R.string.i18n_license_tegaki_summary,
            "licenses/LGPL-2.1.txt",
            R.string.i18n_license_tegaki_note,
            "https://deb.debian.org/debian/pool/main/t/tegaki-zinnia-simplified-chinese/"
        ),
        Entry(
            R.string.i18n_license_pinyin_title,
            R.string.i18n_license_pinyin_summary,
            "licenses/MIT-pinyin-data.txt",
            R.string.i18n_license_pinyin_note,
            "https://github.com/mozillazg/pinyin-data"
        ),
        Entry(
            R.string.i18n_license_rime_title,
            R.string.i18n_license_rime_summary,
            "licenses/GPL-3.0.txt",
            R.string.i18n_license_rime_note,
            "https://github.com/iDvel/rime-ice"
        ),
        Entry(
            R.string.i18n_license_localsend_title,
            R.string.i18n_license_localsend_summary,
            null,
            R.string.i18n_license_localsend_note,
            "https://github.com/localsend/localsend"
        ),
        Entry(
            R.string.i18n_license_fcitx_title,
            R.string.i18n_license_fcitx_summary,
            "licenses/GPL-3.0.txt",
            R.string.i18n_license_fcitx_note,
            "https://github.com/fcitx5-android/fcitx5-android"
        )
    )

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addIntro()
            entries.forEach { entry ->
                addPreference(entry.title, entry.summary) { showLicense(entry) }
            }
        }
    }

    private fun PreferenceScreen.addIntro() {
        val intro = Preference(context).apply {
            setTitle(R.string.i18n_license_intro)
            isSelectable = false
            isIconSpaceReserved = false
        }
        addPreference(intro)
    }

    private fun showLicense(entry: Entry) {
        val context = requireContext()
        val body = buildString {
            append(context.getString(entry.note))
            entry.asset?.let { asset ->
                append("\n\n")
                append(
                    runCatching {
                        context.assets.open(asset).bufferedReader().use { it.readText() }
                    }.getOrElse {
                        context.getString(R.string.i18n_license_missing)
                    }
                )
            }
        }
        val text = TextView(context).apply {
            this.text = body
            textSize = 12f
            setTextIsSelectable(true)
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val builder = materialDialogBuilder(context)
            .setTitle(entry.title)
            .setView(ScrollView(context).apply { addView(text) })
            .setNegativeButton(R.string.i18n_license_close, null)
        entry.url?.let { url ->
            builder.setPositiveButton(R.string.i18n_license_open_url) { _, _ ->
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            }
        }
        builder.show()
    }
}
