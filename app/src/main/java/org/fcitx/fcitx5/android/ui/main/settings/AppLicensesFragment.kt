/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.utils.addPreference
import androidx.lifecycle.lifecycleScope
import com.mikepenz.aboutlibraries.Libs
import com.mikepenz.aboutlibraries.entity.License
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.utils.addCategory

class AppLicensesFragment : PaddingPreferenceFragment() {

    private data class Entry(
        @StringRes val title: Int,
        @StringRes val summary: Int,
        val asset: String?,
        @StringRes val note: Int,
        val url: String?
    )

    private val entries = listOf(
        Entry(R.string.keyboard_font_mi, R.string.font_vendor_license, "licenses/MiSans.txt",
            R.string.font_credit, "https://hyperos.mi.com/font/download"),
        Entry(R.string.keyboard_font_harmony, R.string.font_vendor_license, "licenses/HarmonyOS-Sans.txt",
            R.string.font_credit, "https://developer.huawei.com/consumer/cn/doc/doccenter-ux-design/font-0000001828772001"),
        Entry(R.string.photo_credits, R.string.theme, "theme/credits.txt",
            R.string.photo_credits, null),
        Entry(R.string.key_sound_title, R.string.key_sound_license, "licenses/KeySounds.txt",
            R.string.key_sound_license, "https://github.com/m1ckc3s/procedural-sounds"),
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
            R.string.i18n_license_sensevoice_asr_title,
            R.string.i18n_license_sensevoice_asr_summary,
            "voice/SenseVoiceSmall-LICENSE.md",
            R.string.i18n_license_sensevoice_asr_note,
            "https://huggingface.co/FunAudioLLM/SenseVoiceSmall"
        ),
        Entry(
            R.string.i18n_license_moss_title,
            R.string.i18n_license_moss_summary,
            "licenses/MOSS.txt",
            R.string.i18n_license_moss_note,
            "https://huggingface.co/OpenMOSS-Team/MOSS-TTS-Nano-100M"
        ),
        Entry(
            R.string.i18n_license_cs2w_title,
            R.string.i18n_license_cs2w_summary,
            "licenses/CS2W.txt",
            R.string.i18n_license_cs2w_note,
            "https://github.com/guozishan/CS2W"
        ),
        Entry(
            R.string.i18n_license_youmo_title,
            R.string.i18n_license_youmo_summary,
            "handwriting/youmo/manifest.txt",
            R.string.i18n_license_youmo_note,
            "https://github.com/Sraw/youmo-ime/releases/tag/handwriting-models-20261214"
        ),
        Entry(
            R.string.i18n_license_inkplanes_title,
            R.string.i18n_license_inkplanes_summary,
            "handwriting/youmo/LICENSE-scikit-image.txt",
            R.string.i18n_license_inkplanes_note,
            "https://github.com/scikit-image/scikit-image"
        ),
        Entry(
            R.string.i18n_license_silero_title,
            R.string.i18n_license_silero_summary,
            "licenses/MIT-silero-vad.txt",
            R.string.i18n_license_silero_note,
            "https://github.com/snakers4/silero-vad"
        ),
        Entry(
            R.string.i18n_license_hy_mt_title,
            R.string.i18n_license_hy_mt_summary,
            "translation/Hy-MT2-LICENSE.txt",
            R.string.i18n_license_hy_mt_note,
            "https://huggingface.co/tencent/Hy-MT2-1.8B-1.25Bit-GGUF"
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
            R.string.i18n_license_handwritten_title,
            R.string.i18n_license_handwritten_summary,
            "licenses/APACHE-2.0.txt",
            R.string.i18n_license_handwritten_note,
            "https://huggingface.co/Ismantic/Handwritten"
        ),
        Entry(
            R.string.i18n_license_rare_title,
            R.string.i18n_license_rare_summary,
            "handwriting/PLANGOTHIC-LICENSE-OFL.txt",
            R.string.i18n_license_rare_note,
            "https://github.com/Fitzgerald-Porthmouth-Koenigsegg/Plangothic_Project"
        ),
        Entry(
            R.string.i18n_license_ncnn_title,
            R.string.i18n_license_ncnn_summary,
            "handwriting/handwritten/NCNN-LICENSE.txt",
            R.string.i18n_license_ncnn_note,
            "https://github.com/Tencent/ncnn"
        ),
        Entry(
            R.string.i18n_license_casia_title,
            R.string.i18n_license_casia_summary,
            "handwriting/CASIA-NOTICE.txt",
            R.string.i18n_license_casia_note,
            "https://nlpr.ia.ac.cn/databases/handwriting/Application_form.html"
        ),
        Entry(
            R.string.i18n_license_tegaki_title,
            R.string.i18n_license_tegaki_summary,
            "licenses/LGPL-2.1.txt",
            R.string.i18n_license_tegaki_note,
            "https://deb.debian.org/debian/pool/main/t/tegaki-zinnia-simplified-chinese/"
        ),
        Entry(R.string.i18n_license_wiki_title, R.string.i18n_license_wiki_summary,
            "licenses/Wikimedia-pinyin.txt", R.string.i18n_license_wiki_summary,
            "https://github.com/felixonmars/fcitx5-pinyin-zhwiki/releases/tag/0.3.0"),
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
            addCategory(R.string.i18n_license_about_title) {
                entries.forEach { entry ->
                    addPreference(entry.title, entry.summary) { showLicense(entry) }
                }
            }
        }
        val screen = preferenceScreen ?: return
        val res = resources
        lifecycleScope.launch {
            val libraries = withContext(Dispatchers.IO) {
                val json = res.openRawResource(R.raw.aboutlibraries).bufferedReader().use { it.readText() }
                Libs.Builder().withJson(json).build().libraries.sortedBy {
                    if (it.tag == "native") it.uniqueId.uppercase() else it.uniqueId.lowercase()
                }
            }
            if (screen !== preferenceScreen || !isAdded) return@launch
            screen.addCategory(R.string.licenses_of_third_party_libraries) {
                libraries.forEach { library ->
                    addPreference(
                        title = listOfNotNull(library.uniqueId, library.artifactVersion).joinToString(" · "),
                        summary = library.licenses.joinToString { it.spdxId ?: it.name }
                    ) { showLicenseDialog(library.uniqueId, library.licenses) }
                }
            }
        }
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
    private fun showLicenseDialog(uniqueId: String, licenses: Set<License>): Boolean {
        when (licenses.size) {
            0 -> {}
            1 -> showLicenseContent(licenses.first())
            else -> {
                val licenseArray = licenses.toTypedArray()
                val licenseNames = licenseArray.map { it.spdxId ?: it.name }.toTypedArray()
                materialDialogBuilder(requireContext())
                    .setTitle(uniqueId)
                    .setItems(licenseNames) { _, idx ->
                        showLicenseContent(licenseArray[idx])
                    }
                    .setPositiveButton(android.R.string.cancel, null)
                    .show()
            }
        }
        return true
    }

    private fun showLicenseContent(license: License) {
        if (license.url?.isNotBlank() == true) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(license.url))) }
        }
    }

}
