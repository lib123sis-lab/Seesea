/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 小企鹅输入法 contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import org.fcitx.fcitx5.android.ui.main.settings.SettingsPagedList
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import org.fcitx.fcitx5.android.data.keycustom.KeyLayout
import android.widget.AdapterView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomSpec
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomSpecs
import org.fcitx.fcitx5.android.data.keycustom.KeyCustomStore
import org.fcitx.fcitx5.android.input.keyboard.KeyCustomizer
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.utils.toast
import splitties.dimensions.dp

/** Open the editor directly in Keys & feedback. Existing definitions remain editable there. */
internal class KeyCustomEditor(private val ctx: Context, private val screen: PreferenceScreen) {


    fun attach() {
        screen.addPreference(Preference(ctx).apply {
            key = "key_custom"
            isPersistent = false
            isIconSpaceReserved = false
            setTitle(R.string.key_custom_title)
            setOnPreferenceClickListener { showEditor(null); true }
        })
    }

    private fun delete(spec: KeyCustomSpec, after: () -> Unit) {
        materialDialogBuilder(ctx)
            .setTitle(ctx.getString(R.string.key_custom_delete))
            .setMessage(ctx.getString(R.string.key_custom_delete_confirm, spec.key))
            .setPositiveButton(R.string.key_custom_delete) { _, _ ->
                KeyCustomStore.save(
                    ctx,
                    KeyCustomStore.load(ctx).filterNot { it.matches(spec) }
                )
                after()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showEditor(original: KeyCustomSpec?, after: () -> Unit = {}) {
        val pad = ctx.dp(20)
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, ctx.dp(8), pad, 0)
        }

        fun label(text: Int) = android.widget.TextView(ctx).apply {
            setText(text)
            textSize = 13f
            setPadding(0, ctx.dp(10), 0, ctx.dp(2))
        }

        fun input(hint: Int, value: String, single: Boolean = true) = EditText(ctx).apply {
            this.hint = ctx.getString(hint)
            maxLines = if (single) 1 else 2
            inputType = InputType.TYPE_CLASS_TEXT
            setText(value)
            setSelection(text.length)
        }

        fun fullWidth() = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val popupInput = input(
            R.string.key_custom_popup_hint,
            original?.popup?.joinToString(",").orEmpty()
        )
        val keyInput = input(R.string.key_custom_key_hint, original?.key.orEmpty())

        val layouts = KeyLayout.values()
        val titles = ctx.resources.getStringArray(R.array.custom_key_layouts)
        val nineKeys = KeyCustomizer.nineFaces.keys.toList()
        fun selector(labels: List<String>, index: Int) = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, labels)
            minimumHeight = ctx.dp(48)
            setSelection(index.coerceAtLeast(0))
        }
        val layoutPicker = selector(titles.toList(), (original?.layout ?: KeyLayout.PINYIN).ordinal)
        val ninePicker = selector(nineKeys.map { "$it  ·  " + KeyCustomizer.nineFaces.getValue(it).uppercase() },
            nineKeys.indexOf(original?.key))
        fun scope() = layouts[layoutPicker.selectedItemPosition.coerceAtLeast(0)]
        fun chosenKey() = if (scope() == KeyLayout.NINE) nineKeys[ninePicker.selectedItemPosition.coerceAtLeast(0)]
            else keyInput.text.toString().trim()
        fun defaults() = KeyCustomizer.defaultPopupChars(chosenKey(), scope()).joinToString(",")
        var popupFollowsKey = original == null || original.popup.isEmpty()
        keyInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!popupFollowsKey) return
                popupInput.setText(defaults())
                popupInput.setSelection(popupInput.text.length)
            }
        })
        val textInput = input(R.string.key_custom_text_hint, original?.doubleTapText.orEmpty())

        val modeGroup = RadioGroup(ctx).apply { orientation = RadioGroup.VERTICAL }
        val rbNone = RadioButton(ctx).apply { setText(R.string.key_custom_double_none); id = View.generateViewId() }
        val rbText = RadioButton(ctx).apply { setText(R.string.key_custom_double_text); id = View.generateViewId() }
        val rbAction = RadioButton(ctx).apply { setText(R.string.key_custom_double_action); id = View.generateViewId() }
        listOf(rbNone, rbText, rbAction).forEach { modeGroup.addView(it) }
        when {
            !original?.doubleTapText.isNullOrBlank() -> modeGroup.check(rbText.id)
            !original?.doubleTapAction.isNullOrBlank() -> modeGroup.check(rbAction.id)
            else -> modeGroup.check(rbNone.id)
        }

        val spinner = Spinner(ctx, null, android.R.attr.spinnerStyle).apply {
            val names = KeyCustomSpecs.ACTIONS.map { ctx.getString(it.second) }
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, names)
            val current = KeyCustomSpecs.ACTIONS.indexOfFirst { it.first == original?.doubleTapAction }
            if (current >= 0) setSelection(current)
        }

        popupInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (s?.toString() != defaults()) {
                    popupFollowsKey = false
                }
            }
        })

        fun updateKeys() {
            val nine = scope() == KeyLayout.NINE
            keyInput.visibility = if (nine) View.GONE else View.VISIBLE
            ninePicker.visibility = if (nine) View.VISIBLE else View.GONE
            if (popupFollowsKey) popupInput.setText(defaults())
        }
        val listener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = updateKeys()
        }
        ninePicker.onItemSelectedListener = listener
        layoutPicker.onItemSelectedListener = listener
        container.addView(layoutPicker, fullWidth())
        container.addView(label(R.string.key_custom_key_label))
        container.addView(ninePicker, fullWidth())
        updateKeys()
        container.addView(keyInput, fullWidth())
        container.addView(label(R.string.key_custom_popup_label))
        container.addView(popupInput, fullWidth())
        container.addView(label(R.string.key_custom_double_label))
        container.addView(modeGroup, fullWidth())
        container.addView(textInput, fullWidth())
        container.addView(spinner, fullWidth())

        fun applyVisibility() {
            val checked = modeGroup.checkedRadioButtonId
            textInput.visibility = if (checked == rbText.id) View.VISIBLE else View.GONE
            spinner.visibility = if (checked == rbAction.id) View.VISIBLE else View.GONE
        }
        modeGroup.setOnCheckedChangeListener { _, _ -> applyVisibility() }
        applyVisibility()

        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(android.widget.ScrollView(ctx).apply { addView(container) },
                LinearLayout.LayoutParams(-1, -2, 1f))
        }
        if (original == null) {
            val list = SettingsPagedList(ctx)
            container.addView(list, fullWidth())
            panel.addView(list.footer, -1, -2)
            fun refresh(page: Int) {
                list.show(KeyCustomStore.load(ctx), page, {
                    titles[it.layout.ordinal] + " · " + ctx.getString(R.string.key_custom_row_title, it.key) + "\n" + KeyCustomSpecs.describe(ctx, it)
                }) { spec, current -> showEditor(spec) { refresh(current) } }
            }
            refresh(0)
        }
        val builder = materialDialogBuilder(ctx)
            .setTitle(if (original == null) R.string.key_custom_add else R.string.key_custom_edit)
            .setView(panel)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
        if (original != null) {
            builder.setNeutralButton(R.string.key_custom_delete) { _, _ -> delete(original, after) }
        }
        val dialog = builder.show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val key = chosenKey()
                val popup = if (popupFollowsKey) emptyList() else popupInput.text?.toString().orEmpty()
                    .split(',', '，', ' ')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                val mode = when (modeGroup.checkedRadioButtonId) {
                    rbText.id -> 1
                    rbAction.id -> 2
                    else -> 0
                }
                val dtText = if (mode == 1) textInput.text?.toString().orEmpty().trim() else ""
                val dtAction = if (mode == 2) {
                    KeyCustomSpecs.ACTIONS.getOrNull(spinner.selectedItemPosition)?.first
                } else null
                val spec = KeyCustomSpec(
                    key,
                    popup,
                    dtText.takeIf { it.isNotEmpty() },
                    dtAction, scope()
                )
                val problem = KeyCustomSpecs.validate(spec)
                if (problem != null) {
                    ctx.toast(problemMessage(problem))
                    return@setOnClickListener
                }
                if (spec.isEmpty) {
                    popupInput.error = ctx.getString(R.string.key_custom_empty_summary)
                    popupInput.requestFocus()
                    return@setOnClickListener
                }
                val existing = KeyCustomStore.load(ctx)
                val rest = existing.filterNot { it == original || it.matches(spec) }
                if (rest.size >= KeyCustomSpecs.MAX_ENTRIES) {
                    ctx.toast(ctx.getString(R.string.key_custom_err_too_many, KeyCustomSpecs.MAX_ENTRIES))
                    return@setOnClickListener
                }
                val position = existing.indexOfFirst { it == original || it.matches(spec) }
                val updated = rest.toMutableList()
                updated.add(if (position < 0) rest.size else position.coerceAtMost(rest.size), spec)
                KeyCustomStore.save(ctx, updated)
                dialog.dismiss()
                after()
        }
        if (original == null) {
            keyInput.requestFocus()
            dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        }
    }

    private fun problemMessage(problem: KeyCustomSpecs.Problem): String = when (problem) {
        KeyCustomSpecs.Problem.EMPTY_KEY -> ctx.getString(R.string.key_custom_err_empty_key)
        KeyCustomSpecs.Problem.KEY_TOO_LONG -> ctx.getString(R.string.key_custom_err_key_too_long)
        KeyCustomSpecs.Problem.TOO_MANY_POPUP -> ctx.getString(R.string.key_custom_err_too_many, KeyCustomSpecs.MAX_POPUP)
        KeyCustomSpecs.Problem.POPUP_TOO_LONG -> ctx.getString(R.string.key_custom_err_popup_long)
        KeyCustomSpecs.Problem.TEXT_TOO_LONG -> ctx.getString(R.string.key_custom_err_text_long, KeyCustomSpecs.MAX_TEXT)
    }
}
