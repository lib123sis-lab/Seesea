/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 *
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings

import org.fcitx.fcitx5.android.data.theme.ToolPhase

import android.content.Context
import android.widget.ScrollView
import androidx.fragment.app.activityViewModels
import org.fcitx.fcitx5.android.core.reloadPinyinCustomPhrase
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import android.net.Uri
import kotlinx.coroutines.ensureActive
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.candidates.PinnedCandidates
import org.fcitx.fcitx5.android.data.learning.AndroidLearningEvidenceStorage
import org.fcitx.fcitx5.android.data.dict.PersonalDictionaryRepository
import org.fcitx.fcitx5.android.data.dict.SharedPreferencesUserDictStorage
import org.fcitx.fcitx5.android.data.dict.UserDictKey
import org.fcitx.fcitx5.android.data.dict.UserDictError
import org.fcitx.fcitx5.android.data.dict.UserDictException
import org.fcitx.fcitx5.android.data.dict.UserDictStore
import org.fcitx.fcitx5.android.data.dict.UserDictValidationError
import org.fcitx.fcitx5.android.data.dict.UserDictValidationException
import org.fcitx.fcitx5.android.data.ranking.UserCandidateRanker
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.utils.toast
import java.io.File
import org.fcitx.fcitx5.android.data.dict.DictionaryFormats
import org.fcitx.fcitx5.android.data.dict.DictionaryPack
import org.fcitx.fcitx5.android.data.dict.DictionaryPacks
import androidx.recyclerview.widget.ConcatAdapter
import org.fcitx.fcitx5.android.data.dict.UserDictBatch
import org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex
import org.fcitx.fcitx5.android.utils.queryFileName
import org.fcitx.fcitx5.android.utils.applyNavBarInsetsBottomPadding

/**
 * Only manual entries, user phrases and explicit pins belong on this page.
 *
 */
class PersonalDictionaryFragment internal constructor(
    private val suppliedRepository: PersonalDictionaryRepository? = null,
) : Fragment(R.layout.fragment_personal_dictionary) {

    private val model: MainViewModel by activityViewModels()
    private var batches: ImportBatchAdapter? = null
    private var requestId = 0
    private var phraseReadable = false
    private lateinit var repository: PersonalDictionaryRepository
    private var adapter: PersonalDictionaryAdapter? = null

    /** E6: opens a UTF-8 TSV; the whole file is parsed and validated before anything is written. */
    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
            if (files.isNotEmpty()) importFrom(files.distinct())
        }

    private var guide: org.fcitx.fcitx5.android.data.theme.MascotArtworkView? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        guide = view.findViewById<org.fcitx.fcitx5.android.data.theme.MascotArtworkView>(R.id.dictionary_character).apply {
            hideWhenOriginal = true
            showPhase(ToolPhase.READING)
        }
        val context = requireContext().applicationContext
        repository = suppliedRepository ?: PersonalDictionaryRepository(
            store = UserDictStore(SharedPreferencesUserDictStorage(context)),
            ranker = UserCandidateRanker.get(context),
        )

        val adapter = PersonalDictionaryAdapter(
            onEdit = { editOrUnpin(it) },
            onDelete = { confirmDelete(it) },
        )
        val batchAdapter = ImportBatchAdapter(::confirmBatchRemoval)
        batches = batchAdapter
        view.findViewById<RecyclerView>(R.id.personal_dict_list).apply {
            applyNavBarInsetsBottomPadding()
            layoutManager = LinearLayoutManager(context)
            this.adapter = ConcatAdapter(batchAdapter, adapter)
        }
        this.adapter = adapter

        view.findViewById<MaterialButton>(R.id.personal_dict_add).isEnabled = false
        view.findViewById<MaterialButton>(R.id.personal_dict_add).setOnClickListener {
            showEntryDialog(existing = null)
        }
        view.findViewById<MaterialButton>(R.id.personal_dict_import).setOnClickListener {
            // Document providers assign inconsistent MIME types to vendor dictionaries.
            importLauncher.launch(arrayOf("*/*"))
        }
        reload()
    }

    override fun onDestroyView() {
        guide?.showPhase(null)
        guide = null
        requestId++
        view?.findViewById<RecyclerView>(R.id.personal_dict_list)?.adapter = null
        batches = null
        adapter = null
        super.onDestroyView()
    }

    // ---------- loading ----------

    override fun onStart() {
        super.onStart()
        if (suppliedRepository == null) model.setToolbarTitle(getString(R.string.v2_dict))
    }

    private fun reload() {
        if (view == null) return
        val latest = ++requestId
        val app = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val personal = withContext(Dispatchers.IO) {
                runCatching {
                    val packs = if (suppliedRepository == null) DictionaryPacks.batches(app) else emptyList()
                    repository.personalRows().filter { it.batchId == null } to
                        (packs + repository.importBatches()).sortedByDescending { it.createdAt }
                }
            }
            if (latest != requestId) return@launch
            val (rows, libraries) = personal.getOrElse {
                requireContext().toast(R.string.i18n_personal_dict_error_unknown)
                return@launch
            }
            val engine = if (suppliedRepository == null) model.fcitx else null
            val combined = withContext(Dispatchers.IO) {
                runCatching {
                    if (suppliedRepository != null) return@runCatching rows
                    engine?.runOnReady { Unit }
                    val aliases = repository.phraseTranslations()
                    PersonalPhraseEditor.combined(rows).map { row ->
                        if (!row.phraseOnly) row else row.copy(
                            translation = aliases[UserDictKey.of(row.word, row.code)].orEmpty()
                        )
                    }
                }
            }
            if (latest != requestId) return@launch
            phraseReadable = combined.isSuccess && suppliedRepository == null
            if (combined.isFailure) requireContext().toast(R.string.my_dict_v2_unavailable)
            val ctx = requireContext().applicationContext
            val oldPins = if (suppliedRepository != null) emptyList() else withContext(Dispatchers.IO) {
                PinnedCandidates.snapshot(ctx).flatMap { (code, words) ->
                    words.map { word -> PersonalDictionaryRepository.Row(
                        word, code, UserDictStore.DEFAULT_WEIGHT, false, 0.0,
                        phraseOnly = true, candidatePin = true
                    ) }
                }
            }
            val corrections = if (suppliedRepository != null) emptyList() else runCatching {
                AndroidLearningEvidenceStorage.pinnedKeys().map { key ->
                    val (code, from, to) = key.split('|')
                    PersonalDictionaryRepository.Row(
                        "$from → $to", code, UserDictStore.DEFAULT_WEIGHT, false, 0.0,
                        phraseOnly = true, correctionKey = key
                    )
                }
            }.getOrElse {
                ctx.toast(R.string.i18n_fix2_pinned_load_failed_title)
                emptyList()
            }
            if (latest != requestId) return@launch
            val manual = combined.getOrDefault(rows) + oldPins + corrections
            batches?.submitList(libraries)
            adapter?.submitList(manual)
            view?.findViewById<View>(R.id.personal_dict_empty)?.isVisible =
                manual.isEmpty() && libraries.isEmpty()
            view?.findViewById<MaterialButton>(R.id.personal_dict_add)?.isEnabled = true
        }
    }

    // PersonalPhraseEditor already refreshes the index when migrating legacy entries.
    private fun refreshShortcuts() {
        if (suppliedRepository == null) UserShortcutIndex.reload()
    }

    private fun reloadPhrases() {
        if (!phraseReadable) return
        lifecycleScope.launch {
            runCatching { model.fcitx.runOnReady { reloadPinyinCustomPhrase() } }
                .onFailure { context?.toast(R.string.my_dict_v2_reload_error) }
        }
    }

    private fun storeEntry(
        existing: PersonalDictionaryRepository.Row?, rawWord: String, rawCode: String,
        position: Int?
    ) {
        val word = rawWord.trim()
        val code = UserDictStore.validateCode(rawCode)
        if (code.isEmpty()) throw UserDictException(UserDictError.ILLEGAL_CODE)
        val save: () -> Unit = {
            if (existing == null) repository.add(word, code, position = position).getOrThrow()
            else repository.editPair(existing, word, code, existing.weight, existing.translation, position)
        }
        if (existing?.phraseOrder != null) PersonalPhraseEditor.change(existing, null, "", false, save)
        else {
            save()
            refreshShortcuts()
        }
    }

    private fun showEntryDialog(existing: PersonalDictionaryRepository.Row?) {
        val ctx = requireContext()
        val dialogView = layoutInflater.inflate(R.layout.dialog_personal_dict_entry, null)
        val wordLayout = dialogView.findViewById<TextInputLayout>(R.id.personal_dict_dialog_word)
        val codeLayout = dialogView.findViewById<TextInputLayout>(R.id.personal_dict_dialog_code)
        val positionLayout = dialogView.findViewById<TextInputLayout>(R.id.personal_dict_dialog_position)
        val wordField = dialogView.findViewById<TextInputEditText>(R.id.personal_dict_dialog_word_input)
        val codeField = dialogView.findViewById<TextInputEditText>(R.id.personal_dict_dialog_code_input)
        val positionField = dialogView.findViewById<TextInputEditText>(R.id.personal_dict_dialog_position_input)

        if (existing != null) {
            wordField.setText(existing.word)
            codeField.setText(existing.code)
            positionField.setText(existing.effectivePosition()?.toString().orEmpty())
        }
        val dialog = materialDialogBuilder(ctx)
            .setTitle(if (existing == null) R.string.my_dict_v2_new else R.string.my_dict_v2_edit)
            .setView(ScrollView(ctx).apply { addView(dialogView) })
            .setPositiveButton(R.string.my_dict_v2_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            positive.setOnClickListener {
                val word = wordField.text?.toString().orEmpty()
                val code = PersonalDictionaryImport.normalizePinyin(codeField.text?.toString().orEmpty())
                val rawPosition = positionField.text?.toString()?.trim().orEmpty()
                val position = rawPosition.toIntOrNull()
                for (layout in listOf(wordLayout, codeLayout, positionLayout)) layout.error = null
                if (rawPosition.isNotEmpty() && (position == null || position !in 1..99)) {
                    positionLayout.error = getString(R.string.personal_position_error)
                    return@setOnClickListener
                }
                if (code.isBlank()) {
                    codeLayout.error = getString(R.string.my_dict_v2_code_required)
                    return@setOnClickListener
                }
                positive.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { storeEntry(existing, word, code, position) }
                    }
                    if (!isAdded || !dialog.isShowing) return@launch
                    positive.isEnabled = true
                    val failure = result.exceptionOrNull()
                    if (failure != null) {
                        showFailure(ctx, failure, wordLayout, codeLayout, positionLayout)
                        return@launch
                    }
                    guide?.showPhase(ToolPhase.READY)
                    if (existing?.phraseOrder != null) reloadPhrases()
                    dialog.dismiss()
                    ctx.toast(
                        if (existing == null) getString(R.string.i18n_personal_dict_saved, word.trim())
                        else getString(R.string.i18n_personal_dict_updated)
                    )
                    reload()
                }
            }
        }
        dialog.show()
    }

    private fun editOrUnpin(row: PersonalDictionaryRepository.Row) {
        if (row.correctionKey == null && !row.candidatePin) {
            showEntryDialog(existing = row)
            return
        }
        val ctx = requireContext()
        val key = row.correctionKey
        materialDialogBuilder(ctx)
            .setTitle(getString(R.string.my_dict_unpin_title, entryLabel(row)))
            .setMessage(if (key != null) R.string.i18n_fix2_pinned_unpin_message else R.string.my_dict_unpin_hint)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.i18n_fix2_pinned_unpin_positive) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val done = withContext(Dispatchers.IO) {
                        runCatching {
                            if (key != null) AndroidLearningEvidenceStorage.unpin(key)
                            else PinnedCandidates.unpin(ctx, row.code, row.word)
                        }.getOrDefault(false)
                    }
                    ctx.toast(if (done) R.string.i18n_fix2_pinned_unpinned else R.string.i18n_fix2_pinned_unpin_failed)
                    reload()
                }
            }.show()
    }

    // ---------- delete ----------

    private fun confirmDelete(row: PersonalDictionaryRepository.Row) {
        val ctx = requireContext()
        materialDialogBuilder(ctx)
            .setTitle(R.string.i18n_personal_dict_delete_title)
            .setMessage(getString(R.string.i18n_personal_dict_delete_message, entryLabel(row)))
            .setPositiveButton(R.string.delete) { _, _ -> delete(row) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun delete(row: PersonalDictionaryRepository.Row) {
        val ctx = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val success = withContext(Dispatchers.IO) {
                runCatching {
                    val apply: () -> Unit = {
                        if (row.phraseOnly) repository.changePhraseTranslation(row, row.word, row.code, "")
                        else check(repository.remove(row))
                    }
                    if (row.phraseOrder != null) PersonalPhraseEditor.change(row, null, "", false, apply)
                    else {
                        apply()
                        refreshShortcuts()
                    }
                }.isSuccess
            }
            if (!success) ctx.toast(R.string.my_dict_v2_error)
            else {
                if (row.phraseOrder != null) reloadPhrases()
                ctx.toast(getString(R.string.i18n_personal_dict_deleted, entryLabel(row)))
            }
            reload()
        }
    }
    private fun entryLabel(row: PersonalDictionaryRepository.Row): String =
        if (row.code.isEmpty()) row.word else "${row.word} (${row.code})"

    private fun confirmBatchRemoval(batch: UserDictBatch) {
        val ctx = requireContext()
        materialDialogBuilder(ctx)
            .setTitle(R.string.personal_remove_library)
            .setMessage(getString(R.string.personal_remove_library_message, batch.label(ctx)))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val outcome = withContext(Dispatchers.IO) {
                        runCatching {
                            if (batch.id.matches(PACK_ID)) DictionaryPacks.remove(ctx, batch.id)
                            else repository.removeBatch(batch.id)
                            refreshShortcuts()
                        }
                    }
                    if (outcome.isFailure) ctx.toast(R.string.my_dict_v2_error)
                    reload()
                }
            }.show()
    }

    private suspend fun importOne(ctx: Context, uri: Uri, name: String): DictionaryPack.Summary? {
        val job = kotlinx.coroutines.currentCoroutineContext()
        val checkCancelled = { job.ensureActive() }
        checkCancelled()
        val source = File.createTempFile("dict-", ".import", ctx.cacheDir)
        try {
            requireNotNull(ctx.contentResolver.openInputStream(uri)).use {
                DictionaryFormats.copyLimited(it, source, checkCancelled = checkCancelled)
            }
            val binary = DictionaryFormats.isBinary(source, name)
            return if (binary || source.length() > SMALL_TEXT) {
                DictionaryPacks.install(ctx, name, checkCancelled) { emit ->
                    if (binary) DictionaryFormats.decode(source, checkCancelled) { row ->
                        checkCancelled()
                        emit(row)
                    } else PersonalDictionaryImport.read(source, checkCancelled, emit)
                }
            } else {
                val entries = buildList { PersonalDictionaryImport.read(source, checkCancelled) { add(it) } }
                checkCancelled()
                if (entries.isEmpty()) return null
                val stored = repository.importEntries(entries, name)
                DictionaryPack.Summary(stored.imported.size, stored.skippedCount)
            }
        } finally {
            source.delete()
        }
    }

    private fun importFrom(files: List<Uri>) {
        val ctx = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val button = view?.findViewById<MaterialButton>(R.id.personal_dict_import)
            val label = button?.text
            button?.isEnabled = false
            guide?.showPhase(ToolPhase.READING)
            var acceptedFiles = 0
            val results = mutableListOf<String>()
            try {
                for ((index, uri) in files.withIndex()) {
                    ensureActive()
                    if (files.size > 1) button?.text = "$label  ${index + 1} / ${files.size}"
                    val (name, result, accepted) = withContext(Dispatchers.IO) {
                        val name = runCatching { ctx.contentResolver.queryFileName(uri) }
                            .getOrNull().orEmpty().ifBlank { "#${index + 1}" }
                        val summary = try {
                            importOne(ctx, uri, name).also {
                                if (it != null && it.accepted > 0) refreshShortcuts()
                            }
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            return@withContext Triple(name, ctx.getString(R.string.personal_library_invalid), false)
                        }
                        val message = if (summary == null || summary.accepted + summary.skipped == 0)
                            ctx.getString(R.string.i18n_personal_dict_import_empty)
                        else ctx.getString(R.string.personal_library_added, summary.accepted, summary.skipped)
                        Triple(name, message, (summary?.accepted ?: 0) > 0)
                    }
                    if (accepted) acceptedFiles++
                    if (files.size == 1) ctx.toast(result)
                    else results.add(name.take(100) + "\n" + result)
                }
                guide?.showPhase(when (acceptedFiles) {
                    0 -> ToolPhase.REVIEW
                    files.size -> ToolPhase.READY
                    else -> ToolPhase.REVIEW
                })
                if (results.isNotEmpty()) materialDialogBuilder(ctx)
                    .setTitle(label)
                    .setMessage(results.joinToString("\n\n"))
                    .setPositiveButton(android.R.string.ok, null).show()
                reload()
            } finally {
                button?.text = label
                button?.isEnabled = true
            }
        }
    }

    private fun messageOf(ctx: Context, error: UserDictError): String = when (error) {
        UserDictError.EMPTY_WORD -> ctx.getString(R.string.i18n_personal_dict_error_empty)
        UserDictError.WORD_TOO_LONG ->
            ctx.getString(R.string.i18n_personal_dict_error_too_long, UserDictStore.MAX_PHRASE_LENGTH)
        UserDictError.ILLEGAL_WORD -> ctx.getString(R.string.i18n_personal_dict_error_illegal)
        UserDictError.ILLEGAL_CODE -> ctx.getString(R.string.i18n_personal_dict_error_code)
        UserDictError.DUPLICATE_WORD -> ctx.getString(R.string.i18n_personal_dict_error_duplicate)
        UserDictError.WORD_NOT_FOUND -> ctx.getString(R.string.i18n_personal_dict_error_not_found)
        UserDictError.WEIGHT_OUT_OF_RANGE -> ctx.getString(R.string.personal_position_error)
    }

    private fun validationMessageOf(ctx: Context, error: UserDictValidationError): String = when (error) {
        UserDictValidationError.EmptyWord ->
            ctx.getString(R.string.i18n_personal_dict_validation_empty_word)
        is UserDictValidationError.WordTooLong ->
            ctx.getString(R.string.i18n_personal_dict_validation_word_too_long, error.limit)
        UserDictValidationError.EmptyCode ->
            ctx.getString(R.string.i18n_personal_dict_validation_empty_code)
        is UserDictValidationError.CodeTooLong ->
            ctx.getString(R.string.i18n_personal_dict_validation_code_too_long, error.limit)
        is UserDictValidationError.DuplicateEntry ->
            ctx.getString(R.string.i18n_personal_dict_validation_duplicate, error.word, error.code)
        UserDictValidationError.UnsupportedWordCharacters ->
            ctx.getString(R.string.i18n_personal_dict_validation_illegal_chars)
    }

    /** Puts the rejection on the field that caused it; the page must never crash on bad input. */
    private fun showFailure(
        ctx: Context,
        failure: Throwable,
        wordLayout: TextInputLayout,
        codeLayout: TextInputLayout,
        positionLayout: TextInputLayout,
    ) {
        val validation = (failure as? UserDictValidationException)?.error
        if (validation != null) {
            val target = when (validation) {
                UserDictValidationError.EmptyCode,
                is UserDictValidationError.CodeTooLong -> codeLayout
                else -> wordLayout
            }
            target.error = validationMessageOf(ctx, validation)
            return
        }
        val error = (failure as? UserDictException)?.error
        if (error == null) {
            ctx.toast(getString(R.string.i18n_personal_dict_error_unknown))
            return
        }
        val target = when (error) {
            UserDictError.ILLEGAL_CODE -> codeLayout
            UserDictError.WEIGHT_OUT_OF_RANGE -> positionLayout
            else -> wordLayout
        }
        target.error = messageOf(ctx, error)
    }

    private companion object {
        // Larger lists stay out of SharedPreferences and the learning mirror.
        const val SMALL_TEXT = 256 * 1024
        val PACK_ID = Regex("[0-9a-f]{32}")
    }
}

/** Displays user-owned dictionary entries. */
private class PersonalDictionaryAdapter(
    private val onEdit: (PersonalDictionaryRepository.Row) -> Unit,
    private val onDelete: (PersonalDictionaryRepository.Row) -> Unit,
) : ListAdapter<PersonalDictionaryRepository.Row, PersonalDictionaryAdapter.Holder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(
            LayoutInflater.from(parent.context)
                .inflate(R.layout.item_personal_dictionary, parent, false)
        )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(getItem(position), onEdit, onDelete)
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {

        private val word: TextView = view.findViewById(R.id.personal_dict_word)
        private val meta: TextView = view.findViewById(R.id.personal_dict_meta)
        private val edit: ImageButton = view.findViewById(R.id.personal_dict_edit)
        private val delete: ImageButton = view.findViewById(R.id.personal_dict_delete)
        private val context: Context = view.context

        fun bind(
            row: PersonalDictionaryRepository.Row,
            onEdit: (PersonalDictionaryRepository.Row) -> Unit,
            onDelete: (PersonalDictionaryRepository.Row) -> Unit,
        ) {
            val unpinOnly = row.correctionKey != null || row.candidatePin
            edit.isVisible = !unpinOnly
            delete.isVisible = !unpinOnly
            word.text = row.word
            meta.text = metaOf(row)
            itemView.setOnClickListener { onEdit(row) }
            edit.setOnClickListener { onEdit(row) }
            delete.setOnClickListener { onDelete(row) }
        }

        private fun metaOf(row: PersonalDictionaryRepository.Row): String {
            if (row.correctionKey != null || row.candidatePin) {
                val type = if (row.candidatePin) R.string.my_dict_manual_pin else R.string.my_dict_correction
                return context.getString(type, row.code)
            }
            val code = row.code.ifEmpty { context.getString(R.string.i18n_personal_dict_meta_no_code) }
            val rank = row.effectivePosition()?.let { context.getString(R.string.personal_rank, it) }
                ?: context.getString(if ((row.phraseOrder ?: 0) < 0) R.string.my_dict_v2_disabled
                    else R.string.personal_rank_auto)
            return "$rank · $code"
        }
    }

    companion object {
        private val DIFF =
            object : DiffUtil.ItemCallback<PersonalDictionaryRepository.Row>() {
                override fun areItemsTheSame(
                    oldItem: PersonalDictionaryRepository.Row,
                    newItem: PersonalDictionaryRepository.Row,
                ): Boolean = oldItem.word == newItem.word && oldItem.code == newItem.code &&
                    oldItem.correctionKey == newItem.correctionKey && oldItem.candidatePin == newItem.candidatePin

                override fun areContentsTheSame(
                    oldItem: PersonalDictionaryRepository.Row,
                    newItem: PersonalDictionaryRepository.Row,
                ): Boolean = oldItem == newItem
            }
    }
}

private fun PersonalDictionaryRepository.Row.effectivePosition() =
    position ?: phraseOrder?.takeIf { it > 0 }

private fun UserDictBatch.label(context: Context) = name.ifBlank { context.getString(R.string.personal_library) }

private class ImportBatchAdapter(
    private val onDelete: (UserDictBatch) -> Unit
) : ListAdapter<UserDictBatch, ImportBatchAdapter.Holder>(object : DiffUtil.ItemCallback<UserDictBatch>() {
    override fun areItemsTheSame(oldItem: UserDictBatch, newItem: UserDictBatch) = oldItem.id == newItem.id
    override fun areContentsTheSame(oldItem: UserDictBatch, newItem: UserDictBatch) = oldItem == newItem
}) {
    class Holder(view: View) : RecyclerView.ViewHolder(view)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        LayoutInflater.from(parent.context).inflate(R.layout.item_personal_dictionary, parent, false)
    )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val batch = getItem(position)
        with(holder.itemView) {
            isClickable = false
            isFocusable = false
            findViewById<TextView>(R.id.personal_dict_word).text = batch.label(context)
            findViewById<TextView>(R.id.personal_dict_meta).text =
                context.getString(R.string.personal_library_count, batch.count)
            findViewById<View>(R.id.personal_dict_edit).isVisible = false
            findViewById<View>(R.id.personal_dict_delete).apply {
                contentDescription = context.getString(R.string.personal_remove_library)
                setOnClickListener { onDelete(batch) }
            }
        }
    }
}
