// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.settingsPanel
import org.fcitx.fcitx5.android.ui.main.settings.styleSettingsSheet
import splitties.dimensions.dp

internal enum class SupportChannel(val file: String, val label: Int, val app: String) {
    WECHAT("wechat.png", R.string.support_wechat, "com.tencent.mm"),
    ALIPAY("alipay.jpg", R.string.support_alipay, "com.eg.android.AlipayGphone");

    val path get() = "support/$file"

    fun intentFor(raw: String): Intent? {
        val uri = Uri.parse(raw)
        val valid = when (this) {
            WECHAT -> raw.startsWith("wxp://") && raw.length > 6
            ALIPAY -> uri.scheme == "https" && uri.encodedAuthority == "qr.alipay.com" &&
                !uri.path.isNullOrBlank() && uri.path != "/"
        }
        if (!valid || raw.any { it.isWhitespace() || it.isISOControl() }) return null
        return Intent(Intent.ACTION_VIEW, uri).setPackage(app)
    }
}

class DeveloperSupportSheet : BottomSheetDialogFragment() {
    companion object {
        fun available(context: Context): Boolean {
            val files = context.assets.list("support")?.toSet() ?: return false
            return SupportChannel.entries.all { it.file in files && it.file + ".uri" in files }
        }
    }

    private var channel = SupportChannel.WECHAT
    private var loading: Job? = null
    private val saveWechat = registerForActivityResult(ActivityResultContracts.CreateDocument("image/png")) {
        save(it, SupportChannel.WECHAT)
    }
    private val saveAlipay = registerForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) {
        save(it, SupportChannel.ALIPAY)
    }

    private fun save(uri: Uri?, selected: SupportChannel) {
        if (uri == null) return
        val ctx = requireContext().applicationContext
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.assets.open(selected.path).use { input ->
                        checkNotNull(ctx.contentResolver.openOutputStream(uri, "wt")).use { input.copyTo(it) }
                    }
                }
            }
            Toast.makeText(ctx, if (result.isSuccess) R.string.support_saved else R.string.support_error,
                Toast.LENGTH_SHORT).show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("channel", channel.name)
        super.onSaveInstanceState(outState)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        channel = SupportChannel.entries.firstOrNull { it.name == savedInstanceState?.getString("channel") }
            ?: SupportChannel.WECHAT
        val sheet = super.onCreateDialog(savedInstanceState) as BottomSheetDialog
        val panel = sheet.settingsPanel(R.string.support_heading)
        val ctx = panel.context
        fun label() = TextView(ctx).apply {
            setTextColor(ctx.getColor(R.color.settings_text))
            textSize = 15f
            setPadding(0, ctx.dp(8), 0, ctx.dp(8))
        }.also { panel.addView(it) }
        val hero = ImageView(ctx)
        panel.addView(hero, -1, ctx.dp(76))
        label().setText(R.string.support_intro)
        val row = LinearLayout(ctx)
        panel.addView(row, -1, -2)
        val accent = ctx.getColor(R.color.settings_accent)
        val ink = if (ColorUtils.calculateContrast(Color.WHITE, accent) >= 4.5) Color.WHITE else Color.BLACK
        val tabs = SupportChannel.entries.map { item ->
            MaterialButton(ctx).apply {
                setText(item.label)
                minimumHeight = ctx.dp(48)
                isCheckable = true
                row.addView(this, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    setMargins(ctx.dp(3), 0, ctx.dp(3), 0)
                })
            }
        }
        val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        panel.addView(image, -1, ctx.dp(340))
        val hint = label()
        val save = MaterialButton(ctx).apply {
            setBackgroundColor(accent)
            setTextColor(ink)
            setText(R.string.support_save)
            setOnClickListener {
                val name = "Seesea-" + channel.file
                if (channel == SupportChannel.WECHAT) saveWechat.launch(name) else saveAlipay.launch(name)
            }
        }
        panel.addView(save, -1, -2)
        label().apply { gravity = Gravity.CENTER; setText(R.string.support_thanks) }

        fun select(item: SupportChannel) {
            channel = item
            tabs.forEachIndexed { index, tab ->
                tab.isChecked = index == item.ordinal
                tab.isSelected = tab.isChecked
                tab.setBackgroundColor(ctx.getColor(if (tab.isSelected) R.color.settings_accent else R.color.settings_header))
                tab.setTextColor(if (tab.isSelected) ink else ctx.getColor(R.color.settings_text))
            }
            val name = ctx.getString(item.label)
            hint.text = ctx.getString(R.string.support_hint, name)
            image.contentDescription = ctx.getString(R.string.support_qr, name)
            image.setImageDrawable(null)
            image.setOnLongClickListener(null)
            loading?.cancel()
            loading = lifecycleScope.launch {
                val (bitmap, intent) = withContext(Dispatchers.IO) {
                    val bitmap = ctx.assets.open(item.path).use {
                        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 })
                    }
                    val raw = ctx.assets.open(item.path + ".uri").bufferedReader().use { it.readText() }
                    bitmap to item.intentFor(raw)
                }
                image.setImageBitmap(bitmap)
                image.setOnLongClickListener {
                    if (intent == null || runCatching { startActivity(intent) }.isFailure) {
                        hint.text = ctx.getString(R.string.support_fallback, name)
                        Toast.makeText(ctx, hint.text, Toast.LENGTH_LONG).show()
                    }
                    true
                }
            }
        }
        tabs.forEachIndexed { index, button -> button.setOnClickListener { select(SupportChannel.entries[index]) } }
        select(channel)
        lifecycleScope.launch {
            hero.setImageBitmap(withContext(Dispatchers.IO) {
                ctx.assets.open("theme/ext/v2/nankanhai/states/smile.webp").use { BitmapFactory.decodeStream(it) }
            })
        }
        sheet.setContentView(NestedScrollView(ctx).apply { addView(panel) })
        return sheet
    }

    override fun onStart() {
        super.onStart()
        (dialog as? BottomSheetDialog)?.styleSettingsSheet()
    }
}
