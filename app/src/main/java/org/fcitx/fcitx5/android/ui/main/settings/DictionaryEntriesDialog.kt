// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.app.Dialog
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.reloadPinyinDict
import org.fcitx.fcitx5.android.data.pinyin.DictionaryTextEditor
import org.fcitx.fcitx5.android.data.pinyin.ImportedDictionaryEditor
import org.fcitx.fcitx5.android.data.pinyin.PinyinDictManager
import org.fcitx.fcitx5.android.ui.main.MainViewModel

/** Paginated native entries, without loading a half-million-word list into Android views. */
class DictionaryEntriesDialog : DialogFragment() {
    private val model: MainViewModel by activityViewModels()
    private var editor: ImportedDictionaryEditor? = null
    private var busy = false
    private var offset = 0
    private var query = ""
    private var rows = emptyList<DictionaryTextEditor.Entry>()
    private lateinit var status: TextView
    private lateinit var list: ListView
    private lateinit var previous: MaterialButton
    private lateinit var next: MaterialButton
    private lateinit var add: MaterialButton
    private lateinit var search: MaterialButton

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val padding = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
        }
        val input = TextInputEditText(ctx).apply {
            setSingleLine(); imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        root.addView(TextInputLayout(ctx).apply { hint = getString(R.string.i18n_dict_search_hint); addView(input) })
        search = MaterialButton(ctx, null, android.R.attr.borderlessButtonStyle).apply {
            text = getString(R.string.i18n_dict_search); setOnClickListener { query = input.text.toString(); offset = 0; load() }
        }
        root.addView(search)
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) { search.performClick(); true } else false
        }
        status = TextView(ctx).apply { text = getString(R.string.i18n_dict_reading) }
        root.addView(status)
        list = ListView(ctx).apply {
            setOnItemClickListener { _, _, index, _ ->
                val entry = rows[index]
                val builder = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(ctx).setTitle(entry.word)
                    .setMessage(getString(R.string.i18n_dict_pinyin, entry.pinyin.replace('\'', ' ')))
                    .setNegativeButton(R.string.i18n_dict_back, null)
                if (editor?.editable == true) builder.setPositiveButton(R.string.i18n_dict_delete_entry) { _, _ ->
                    mutate(null, entry)
                }
                builder.show()
            }
        }
        root.addView(list, LinearLayout.LayoutParams(-1,
            (resources.displayMetrics.heightPixels * 0.36f).toInt()))
        val controls = LinearLayout(ctx)
        fun button(label: String, action: () -> Unit) = MaterialButton(ctx, null,
            android.R.attr.borderlessButtonStyle).apply {
            text = label; setOnClickListener { action() }
            controls.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
        }
        previous = button(getString(R.string.i18n_dict_previous)) { offset = (offset - ImportedDictionaryEditor.PAGE_SIZE).coerceAtLeast(0); load() }
        add = button(getString(R.string.i18n_dict_add_entry)) { addWord() }
        next = button(getString(R.string.i18n_dict_next)) { offset += ImportedDictionaryEditor.PAGE_SIZE; load() }
        root.addView(controls)
        setBusy(true)
        lifecycleScope.launch {
            var opened: ImportedDictionaryEditor? = null
            try {
                withContext(Dispatchers.IO) {
                    opened = PinyinDictManager.openEditor(requireArguments().getString("file")!!)
                }
                editor = opened
                load()
            } catch (error: Exception) {
                if (isActive) { status.text = error.localizedMessage; setBusy(false) }
            } finally { if (!isActive) opened?.close() }
        }
        return org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(ctx).setTitle(R.string.i18n_dict_entries_title)
            .setView(root).setNegativeButton(R.string.i18n_dict_close, null).create()
    }

    private fun setBusy(value: Boolean, hasMore: Boolean = false) {
        busy = value
        previous.isEnabled = !value && offset > 0
        next.isEnabled = !value && hasMore
        add.isEnabled = !value && editor?.editable == true
        search.isEnabled = !value && editor != null
        list.isEnabled = !value
    }

    private fun load() {
        val current = editor ?: return
        setBusy(true)
        lifecycleScope.launch {
            try {
                var page = withContext(Dispatchers.IO) { current.page(query, offset) }
                if (page.entries.isEmpty() && offset > 0) {
                    offset = (offset - ImportedDictionaryEditor.PAGE_SIZE).coerceAtLeast(0)
                    page = withContext(Dispatchers.IO) { current.page(query, offset) }
                }
                rows = page.entries
                list.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1,
                    rows.map { "${it.word}  ·  ${it.pinyin.replace('\'', ' ')}" })
                status.text = if (current.createsPersonalCopy) getString(R.string.i18n_dict_personal_copy_note) else
                    if (rows.isEmpty()) getString(R.string.i18n_dict_no_matches) else getString(R.string.i18n_dict_page_status, offset + 1, offset + rows.size)
                setBusy(false, page.hasMore)
            } catch (error: Exception) {
                if (isActive) { status.text = error.localizedMessage; setBusy(false) }
            }
        }
    }

    private fun addWord() {
        if (busy) return
        val ctx = requireContext()
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
        }
        fun field(label: String): TextInputEditText = TextInputEditText(ctx).also { edit ->
            edit.setSingleLine()
            root.addView(TextInputLayout(ctx).apply { hint = label; addView(edit) })
        }
        val word = field(getString(R.string.i18n_dict_word))
        val pinyin = field(getString(R.string.i18n_dict_pinyin_hint))
        val prompt = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(ctx).setTitle(R.string.i18n_dict_add_entry).setView(root)
            .setNegativeButton(R.string.i18n_dict_cancel, null).setPositiveButton(R.string.i18n_dict_save, null).create()
        prompt.setOnShowListener {
            prompt.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    val entry = DictionaryTextEditor.addition(word.text.toString(), pinyin.text.toString())
                    prompt.dismiss(); mutate(entry, null)
                } catch (error: IllegalArgumentException) { pinyin.error = error.localizedMessage }
            }
        }
        prompt.show()
    }

    private fun mutate(addition: DictionaryTextEditor.Entry?, removal: DictionaryTextEditor.Entry?) {
        if (busy) return
        val current = editor ?: return
        if (current.createsPersonalCopy) {
            org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(requireContext()).setTitle(R.string.i18n_dict_save_personal_title)
                .setMessage(R.string.i18n_dict_save_personal_message)
                .setNegativeButton(R.string.i18n_dict_cancel, null)
                .setPositiveButton(R.string.i18n_dict_save_personal) { _, _ -> saveMutation(current, addition, removal) }.show()
        } else saveMutation(current, addition, removal)
    }

    private fun saveMutation(current: ImportedDictionaryEditor, addition: DictionaryTextEditor.Entry?, removal: DictionaryTextEditor.Entry?) {
        if (busy) return
        setBusy(true)
        lifecycleScope.launch {
            try {
                withContext(NonCancellable + Dispatchers.IO) {
                    current.update(addition, removal)
                    model.fcitx.runOnReady { reloadPinyinDict() }
                }
                load()
            } catch (error: Exception) {
                if (isActive) { status.text = error.localizedMessage; setBusy(false) }
            }
        }
    }

    override fun onDestroy() {
        val current = editor
        val manager = parentFragmentManager
        editor = null
        // A save already in progress finishes before cleanup, without blocking the UI thread.
        lifecycleScope.launch(NonCancellable + Dispatchers.IO) {
            current?.close()
            withContext(Dispatchers.Main) {
                if (!manager.isDestroyed) manager.setFragmentResult("dictionary-editor-updated", Bundle.EMPTY)
            }
        }
        super.onDestroy()
    }

    companion object {
        fun newInstance(fileName: String) = DictionaryEntriesDialog().apply {
            arguments = Bundle().apply { putString("file", fileName) }
        }
    }
}
