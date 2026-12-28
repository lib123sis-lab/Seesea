// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.checkbox.MaterialCheckBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard.Rule
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.ui.main.SettingsPalette
import splitties.dimensions.dp
import java.text.Collator

internal object FloatingAppsPicker {
    private data class App(val id: String, val name: String)

    private fun Rule.label() = when (this) {
        Rule.DEFAULT -> R.string.compact_apps_rule_default
        Rule.ALWAYS -> R.string.compact_apps_rule_always
        Rule.WINDOW_ONLY -> R.string.compact_apps_rule_window_only
        Rule.NEVER -> R.string.compact_apps_rule_never
    }

    private class AppRow(ctx: Context) : LinearLayout(ctx) {
        private val title = TextView(ctx).apply {
            textSize = 16f
            setTextColor(ctx.getColor(R.color.settings_text))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        private val summary = TextView(ctx).apply { textSize = 14f }

        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dp(60)
            setPaddingRelative(ctx.dp(4), ctx.dp(7), 0, ctx.dp(7))
            addView(LinearLayout(ctx).apply {
                orientation = VERTICAL
                addView(title)
                addView(summary)
            }, LayoutParams(0, -2, 1f))
            addView(ImageView(ctx).apply {
                setImageResource(R.drawable.ic_seesea_chevron_right)
                imageTintList = ColorStateList.valueOf(ctx.getColor(R.color.settings_secondary))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, ctx.dp(24), ctx.dp(24))
        }

        fun bind(app: App, label: Int, color: Int) {
            title.text = app.name
            summary.setText(label)
            summary.setTextColor(color)
        }
    }

    /** Query the same launch targets as the home screen, including games and launcher aliases. */
    private suspend fun launchableApps(pm: PackageManager): List<App> = withContext(Dispatchers.IO) {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        val apps = linkedMapOf<String, String>()
        for (entry in activities) {
            ensureActive()
            val info = entry.activityInfo ?: continue
            val id = info.packageName
            if (!info.exported || id in apps) continue
            if (Build.VERSION.SDK_INT >= 24 && info.applicationInfo.flags and ApplicationInfo.FLAG_SUSPENDED != 0) continue
            val name = try {
                entry.loadLabel(pm).toString().trim().substringBefore('\n')
            } catch (_: RuntimeException) {
                // The package may have been uninstalled while its label was loading.
                continue
            }
            apps[id] = name.ifBlank { id }
        }
        val counts = apps.values.groupingBy { it }.eachCount()
        val order = Collator.getInstance()
        apps.map { (id, name) -> App(id, if (counts[name] == 1) name else "$name · $id") }
            .sortedWith { a, b -> order.compare(a.name, b.name) }
    }

    fun show(context: Context, onChanged: () -> Unit) {
        val builder = materialDialogBuilder(context)
        val ctx = builder.context
        val accent = ColorStateList.valueOf(SettingsPalette.menuAccent(ctx))
        val ink = ctx.getColor(R.color.settings_text)
        val muted = ctx.getColor(R.color.settings_secondary)
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(20), ctx.dp(8), ctx.dp(20), 0)
            isFocusableInTouchMode = true
        }
        val search = EditText(ctx).apply {
            setHint(R.string.compact_apps_search)
            setTextColor(ink)
            setHintTextColor(muted)
            backgroundTintList = accent
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE
            minHeight = ctx.dp(48)
            isSaveEnabled = false
        }
        val configuredOnly = MaterialCheckBox(ctx).apply {
            setTextColor(ink)
            buttonTintList = accent
            minHeight = ctx.dp(48)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            isSaveEnabled = false
        }
        val list = ListView(ctx).apply { divider = null }
        val empty = TextView(ctx).apply {
            setText(R.string.loading)
            setTextColor(muted)
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        content.addView(search, -1, -2)
        content.addView(configuredOnly, -1, -2)
        val height = (ctx.resources.configuration.screenHeightDp / 2).coerceAtMost(400)
        content.addView(FrameLayout(ctx).apply {
            addView(list, -1, -1)
            addView(empty, -1, -1)
        }, LinearLayout.LayoutParams(-1, ctx.dp(height), 1f))
        list.emptyView = empty
        val dialog = builder.setTitle(R.string.compact_apps_picker_title)
            .setView(content).setPositiveButton(R.string.done, null).create()

        var configured = CompactKeyboard.apps()
        var apps: List<App>? = null
        var rows = emptyList<App>()
        fun updateCount() {
            configuredOnly.text = ctx.getString(R.string.compact_apps_selected_only, configured.size)
        }
        fun filter() {
            val all = apps ?: return
            val query = search.text.toString().trim()
            rows = all.filter {
                (!configuredOnly.isChecked || it.id in configured) && it.name.contains(query, ignoreCase = true)
            }
            empty.setText(if (configuredOnly.isChecked && configured.isEmpty()) R.string.compact_apps_no_selection
                else R.string.compact_apps_no_matches)
            (list.adapter as BaseAdapter).notifyDataSetChanged()
        }
        list.adapter = object : BaseAdapter() {
            override fun getCount() = rows.size
            override fun getItem(position: Int) = rows[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val app = getItem(position)
                val rule = if (app.id in configured) CompactKeyboard.rule(app.id) else Rule.DEFAULT
                return (convertView as? AppRow ?: AppRow(ctx)).apply {
                    bind(app, rule.label(), if (rule == Rule.DEFAULT) muted else accent.defaultColor)
                }
            }
        }
        val labels = Rule.entries.map { ctx.getString(it.label()) }.toTypedArray()
        var ruleDialog: AlertDialog? = null
        list.setOnItemClickListener { _, _, position, _ ->
            if (ruleDialog?.isShowing == true) return@setOnItemClickListener
            val app = rows.getOrNull(position) ?: return@setOnItemClickListener
            val current = CompactKeyboard.rule(app.id)
            ruleDialog = materialDialogBuilder(context)
                .setTitle(app.name)
                .setSingleChoiceItems(labels, current.ordinal) { picker, index ->
                    picker.dismiss()
                    val rule = Rule.entries[index]
                    if (rule != current) {
                        CompactKeyboard.selectRule(app.id, rule)
                        configured = CompactKeyboard.apps()
                        updateCount()
                        filter()
                        onChanged()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener { if (ruleDialog === it) ruleDialog = null }
                .show()
        }
        updateCount()
        configuredOnly.setOnCheckedChangeListener { _, _ -> filter() }
        search.doAfterTextChanged { filter() }
        val owner = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<LifecycleOwner>().firstOrNull()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) {
                ruleDialog?.dismiss()
                dialog.dismiss()
            }
        }
        owner?.lifecycle?.addObserver(observer)
        dialog.setOnDismissListener {
            ruleDialog?.dismiss()
            owner?.lifecycle?.removeObserver(observer)
        }
        dialog.show()
        dialog.lifecycleScope.launch {
            apps = try {
                launchableApps(ctx.packageManager)
            } catch (_: RuntimeException) {
                ensureActive()
                empty.setText(R.string.compact_apps_unavailable)
                return@launch
            }
            filter()
        }
    }
}
