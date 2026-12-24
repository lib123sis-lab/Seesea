// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.fcitx.fcitx5.android.ui.main.settings.BackupDocument
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.backup.*
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
import org.fcitx.fcitx5.android.input.candidates.UserShortcutIndex
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.ranking.LearningRecords
import org.fcitx.fcitx5.android.utils.versionCodeCompat
import org.fcitx.fcitx5.android.utils.toast
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.coroutines.resume
import org.fcitx.fcitx5.android.R

/** ZIP intake and explicit restore actions; verification stays inside each transaction. */
internal class ModularBackupImport(private val fragment: Fragment) {

    private companion object {
        /** Whole prompt sequence of one import never exceeds this. */
        const val PROMPT_BUDGET_MS = 3_000L
        /** Upper bound of prompts a single import can show, used to split the budget up front. */
        const val PROMPT_SLOT_COUNT = 6
        /** Name of the modular archive manifest, written after every payload entry. */
        const val MANIFEST_NAME = "manifest.json"
        /** Every modular payload entry lives under this prefix; the legacy ZIP has none. */
        const val ENTRIES_PREFIX = "entries/"
        /** Root-level usage table used by the standalone learning-records ZIP. */
        const val LEGACY_USAGE_NAME = "usage.tsv"
        /** Root-level metadata of the standalone learning-records ZIP. */
        const val LEGACY_META_NAME = "meta.json"
        /** A probe only needs to see the manifest or the usage table, never the whole central directory. */
        const val MAX_PROBE_ENTRIES = 64

    }

    private enum class RestoreAction { PINS, IMAGES, FILES, TOOLBAR, CUSTOM_KEYS, KEYBOARD, LEARNING, LEARNING_RECORDS, TELEMETRY, DICTIONARY, PACKS, APPEARANCE, CLIPBOARD }

    /** Which archive the user picked; the learning ZIP merged into user data must stay importable. */
    private enum class ArchiveShape { MODULAR, LEGACY_LEARNING, UNKNOWN }
    private val context = fragment.requireContext().applicationContext
    private var operation: Job? = null
    private var dialog: AlertDialog? = null
    /**
     * Every prompt of one import shares a single three second budget, split evenly between them, so
     * the whole prompt sequence is over quickly while the restore keeps running in the background.
     */
    private var promptDeadline = 0L
    private var promptSlotMs = PROMPT_BUDGET_MS
    private var progress: AlertDialog? = null
        set(value) {
            field = value
            if (value != null) {
                val now = android.os.SystemClock.uptimeMillis()
                val left = promptDeadline - now
                val slot = if (left <= 0L) 1L else minOf(promptSlotMs, left).coerceAtLeast(1L)
                Handler(Looper.getMainLooper()).postDelayed({
                    runCatching { if (value.isShowing) value.dismiss() }
                }, slot)
            }
        }

    /** Restart the shared budget; [prompts] is how many prompts this import may still show. */
    private fun beginPromptBudget(prompts: Int) {
        promptDeadline = android.os.SystemClock.uptimeMillis() + PROMPT_BUDGET_MS
        promptSlotMs = PROMPT_BUDGET_MS / prompts.coerceAtLeast(1)
    }
    private val launcher = fragment.registerForActivityResult(BackupDocument) { uri ->
        parents.clear()
        if (uri != null) inspect(uri)
    }
    private val parents = mutableMapOf<String, Uri>()
    private var requestedParent: Pair<Uri, BackupParent>? = null
    private val parentPicker = fragment.registerForActivityResult(BackupDocument) { selected ->
        val pending = requestedParent
        requestedParent = null
        if (pending != null && selected != null) {
            parents[pending.second.sha256] = selected
            inspect(pending.first)
        }
    }

    fun closeUi() {
        operation?.cancel()
        dialog?.dismiss(); progress?.dismiss()
        dialog = null
    }

    fun showPicker() {
        if (operation?.isCompleted == false || dialog != null) return
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            try { launcher.launch(BackupDocument.request(context)) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { fragment.context?.toast(context.getString(R.string.i18n_models_backup_picker_failed)) }
        }
    }

    /**
     * Reads only the entry names of the picked ZIP. A modular archive keeps its payload under
     * `entries/` (the manifest closes the archive), while the retired learning-records ZIP is flat
     * and carries `usage.tsv` next to `meta.json` at the root. Either marker identifies the format
     * without extracting payloads.
     */
    private suspend fun probeArchive(uri: Uri): ArchiveShape = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ZipInputStream(BufferedInputStream(stream)).use { zip ->
                    var modular = false
                    var legacy = false
                    var seen = 0
                    var entry = zip.nextEntry
                    while (entry != null && seen < MAX_PROBE_ENTRIES) {
                        val name = entry.name.trimStart('/')
                        when {
                            name == MANIFEST_NAME || name.startsWith(ENTRIES_PREFIX) -> {
                                modular = true
                                break
                            }

                            name == LEGACY_USAGE_NAME || name == LEGACY_META_NAME -> legacy = true
                        }
                        seen++
                        entry = zip.nextEntry
                    }
                    when {
                        modular -> ArchiveShape.MODULAR
                        legacy -> ArchiveShape.LEGACY_LEARNING
                        else -> ArchiveShape.UNKNOWN
                    }
                }
            }
        }.getOrNull() ?: ArchiveShape.UNKNOWN
    }

    /** Returns true to merge, false to overwrite, null when the user cancelled. */
    private suspend fun askLegacyLearningMerge(): Boolean? = suspendCancellableCoroutine<Boolean?> { continuation ->
        val builder = org.fcitx.fcitx5.android.ui.common.materialDialogBuilder(fragment.requireContext())
            .setTitle(context.getString(R.string.i18n_settings_learning_import_confirm_title))
            .setMessage(context.getString(R.string.i18n_settings_learning_import_confirm_message))
            .setPositiveButton(context.getString(R.string.i18n_settings_learning_import_merge)) { _, _ ->
                if (continuation.isActive) continuation.resume(true)
            }
            .setNeutralButton(context.getString(R.string.i18n_settings_learning_import_overwrite)) { _, _ ->
                if (continuation.isActive) continuation.resume(false)
            }
            .setNegativeButton(context.getString(R.string.i18n_models_cancel), null)
        val choice = builder.create()
        choice.setOnDismissListener { if (continuation.isActive) continuation.resume(null) }
        continuation.invokeOnCancellation { Handler(Looper.getMainLooper()).post { choice.dismiss() } }
        choice.show()
    }

    /** Restores a ZIP written by the retired standalone learning-records exporter. */
    private suspend fun importLegacyLearningRecords(uri: Uri) {
        val merge = askLegacyLearningMerge() ?: return
        // The probe ran before the prompt budget was consumed; a legacy restore is small, so give
        // the progress dialog its own fresh slot instead of inheriting an almost expired one.
        beginPromptBudget(1)
        progress = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(fragment.requireContext())
            .setMessage(context.getString(R.string.i18n_models_backup_learning_records_progress))
            .setCancelable(true).show()
        val outcome = LearningRecords.restoreFrom(uri, merge)
        progress?.dismiss(); progress = null
        outcome
            .onSuccess { count -> context.toast(context.getString(R.string.i18n_settings_learning_import_done, count)) }
            .onFailure {
                Timber.w(it, "legacy learning-records import failed")
                context.toast(context.getString(R.string.i18n_settings_learning_import_failed))
            }
    }

    private fun inspect(uri: Uri) {
        if (operation?.isCompleted == false) return
        operation = fragment.lifecycleScope.launch {
            var prepared: BackupImportPreparation.Prepared? = null
            try {
                beginPromptBudget(PROMPT_SLOT_COUNT)
                // Learning records now travel inside the user-data archive. A ZIP written by the
                // old standalone exporter is flat (meta.json/usage.tsv/aliases.tsv at the root),
                // so route it to the same merge/overwrite restore instead of failing inspection.
                if (probeArchive(uri) == ArchiveShape.LEGACY_LEARNING) {
                    importLegacyLearningRecords(uri)
                    return@launch
                }
                loading(context.getString(R.string.i18n_models_backup_isolating))
                val coroutine = currentCoroutineContext()
                withContext(Dispatchers.IO) {
                    val cache = File(context.cacheDir, "modular-imports")
                    check(cache.isDirectory || cache.mkdirs())
                    val legacy = BackupImportPreparation.LegacyOptions(
                        setOf(BackupModule.USER_CONTENT, BackupModule.SETTINGS), AndroidBackupPreferences.allowedKeys())
                    // Refuse archives written by a newer build before preview: their preference keys
                    // and manifest fields may be unknown to this version (classified as FORMAT).
                    val currentVersionCode = context.packageManager
                        .getPackageInfo(context.packageName, 0).versionCodeCompat
                    prepared = BackupImportPreparation.prepare(
                        requireNotNull(context.contentResolver.openInputStream(uri)), cache, context.packageName,
                        legacy = legacy, checkCancelled = { coroutine.ensureActive() },
                        currentVersionCode = currentVersionCode, lookup = { parent ->
                            val saved = context.getSharedPreferences("auto-export-checks", android.content.Context.MODE_PRIVATE)
                                .getString(parent.sha256, null)
                            val candidate = parents[parent.sha256] ?: saved?.let { Uri.parse(it) }
                            candidate?.let { runCatching { context.contentResolver.openInputStream(it) }.getOrNull() }
                        })
                }
                coroutine.ensureActive()
                dialog?.dismiss(); dialog = null; progress?.dismiss(); progress = null
                val session = requireNotNull(prepared)
                val rows = session.inspected.manifest.entries
                // Re-inspecting walks the staged tree and re-hashes payloads; every restore step and
                // every capability check needs the same snapshot, so take it exactly once.
                val inspection = withContext(Dispatchers.IO) { session.reinspect() }
                val hasPersonalFiles = rows.any { it.root == BackupRoot.PINYIN_USER || it.root == BackupRoot.USER_DICTIONARIES || it.root == BackupRoot.ENGLISH_USER }
                val canRestoreFiles = hasPersonalFiles && withContext(Dispatchers.IO) {
                    runCatching { AndroidPersonalFileRestore.eligibility(inspection,
                        NativeBackupFingerprint.compute(File(context.applicationInfo.nativeLibraryDir))) }.getOrDefault(false)
                }
                val customKeys = if (rows.any { it.root == BackupRoot.PREFERENCES }) withContext(Dispatchers.IO) {
                    runCatching { AndroidToolbarSettingsRestore.plan(inspection, customOnly = true) }.getOrNull()
                } else null
                val canRestoreToolbar = rows.any { it.root == BackupRoot.PREFERENCES } && withContext(Dispatchers.IO) {
                    runCatching { AndroidToolbarSettingsRestore.plan(inspection); true }
                        .onFailure { android.util.Log.w("BackupRestore", "toolbar plan failed: " + it, it) }
                        .getOrDefault(false)
                }
                val controls = withContext(Dispatchers.IO) { BackupTypingControls.read(inspection) }
                val inputPlan = withContext(Dispatchers.IO) {
                    runCatching { AndroidKeyboardSettingsRestore.plan(inspection) }.getOrNull()
                }
                val canRestoreKeyboard = inputPlan != null || BackupTypingControls.hasInput(controls)
                val canRestoreLearningRecords = withContext(Dispatchers.IO) {
                    runCatching { AndroidLearningDataRestore.canRestore(inspection) }.getOrDefault(false)
                }
                val canRestoreTelemetry = withContext(Dispatchers.IO) {
                    runCatching { AndroidInputTelemetryRestore.canRestore(inspection) }.getOrDefault(false)
                }
                val appearance = AndroidKeyboardSettingsRestore.Group.APPEARANCE
                val clipboard = AndroidKeyboardSettingsRestore.Group.CLIPBOARD
                val themes = withContext(Dispatchers.IO) { AndroidThemeBackup.plan(inspection) }
                val hasAppearance = rows.any { it.root == BackupRoot.APPEARANCE }
                val (stylePlan, clipboardPlan) = withContext(Dispatchers.IO) {
                    if (hasAppearance) AndroidPortableBackup.readAppearance(inspection)
                    if (rows.any { it.root == BackupRoot.MY_DICTIONARY }) AndroidPortableBackup.readDictionary(inspection)
                    if (rows.any { it.root == BackupRoot.DICT_PACKS }) AndroidPortableBackup.readPacks(inspection)
                    val names = themes.map { it.name }.toSet()
                    runCatching { AndroidKeyboardSettingsRestore.plan(inspection, appearance, names) }.getOrNull() to
                        runCatching { AndroidKeyboardSettingsRestore.plan(inspection, clipboard) }.getOrNull()
                }
                val actions = selectRestoreActions(rows, hasAppearance || themes.isNotEmpty() || stylePlan != null,
                    clipboardPlan != null || BackupTypingControls.hasClipboard(controls), canRestoreFiles, canRestoreToolbar, customKeys != null, canRestoreKeyboard,
                    canRestoreLearningRecords, canRestoreTelemetry)
                // Known now: split the remainder of the budget evenly over the prompts still to come.
                val nowMs = android.os.SystemClock.uptimeMillis()
                val leftMs = (promptDeadline - nowMs).coerceAtLeast(0L)
                promptSlotMs = (leftMs / (actions.size + 1).coerceAtLeast(1)).coerceAtLeast(1L)
                if (RestoreAction.PINS in actions) {
                    coroutine.ensureActive()
                    progress?.dismiss()
                    progress = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(fragment.requireContext())
                        .setMessage(context.getString(R.string.i18n_models_backup_pins_progress)).setCancelable(true).show()
                    val restored = withContext(Dispatchers.IO) {
                        val bytes = BackupPinnedClipboard.readPayload(inspection)
                        ClipboardManager.restorePinned(bytes)
                    }
                    context.toast(context.getString(R.string.i18n_models_backup_pins_done,
                        restored.inserted, restored.repinned, restored.alreadyPinned))
                }
                if (RestoreAction.IMAGES in actions) {
                    coroutine.ensureActive()
                    progress?.dismiss()
                    progress = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(fragment.requireContext())
                        .setMessage(context.getString(R.string.i18n_models_backup_images_progress)).setCancelable(true).show()
                    val restored = withContext(Dispatchers.IO) {
                        org.fcitx.fcitx5.android.data.clipboard.PinnedImages.restore(context, inspection)
                    }
                    context.toast(context.getString(R.string.i18n_models_backup_images_done,
                        restored.inserted, restored.existing))
                }
                if (RestoreAction.LEARNING in actions) {
                    coroutine.ensureActive()
                    progress?.dismiss()
                    progress = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(fragment.requireContext())
                        .setMessage(context.getString(R.string.i18n_models_backup_learning_progress))
                        .setCancelable(true).show()
                    // Keep staging alive until the worker finishes. A blocking Future.get on the
                    // main thread used to freeze the dialog for up to 15 seconds.
                    val count = withContext(Dispatchers.IO) {
                        val payload = BackupLearningState.readPayload(inspection)
                        val restored = org.fcitx.fcitx5.android.data.learning.AndroidLearningEvidenceStorage
                            .restore(payload.bytes)
                        if (restored) payload.records else -1
                    }
                    context.toast(if (count < 0) context.getString(R.string.i18n_models_backup_learning_busy)
                        else context.getString(R.string.i18n_models_backup_learning_done, count))
                }
                if (RestoreAction.TOOLBAR in actions) {
                    coroutine.ensureActive()
                    progress?.dismiss()
                    progress = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(fragment.requireContext())
                        .setMessage(context.getString(R.string.i18n_models_backup_toolbar_progress)).setCancelable(false).show()
                    val plan = withContext(Dispatchers.IO) { AndroidToolbarSettingsRestore.plan(inspection) }
                    coroutine.ensureActive()
                    val restored = withContext(NonCancellable + Dispatchers.Main.immediate) {
                        AndroidToolbarSettingsRestore.apply(context, plan)
                    }
                    context.toast(context.getString(R.string.i18n_models_backup_toolbar_done, restored))
                }
                if (RestoreAction.CUSTOM_KEYS in actions) {
                    coroutine.ensureActive()
                    withContext(NonCancellable + Dispatchers.Main.immediate) {
                        AndroidToolbarSettingsRestore.apply(context, requireNotNull(customKeys))
                    }
                }
                if (RestoreAction.KEYBOARD in actions) {
                    coroutine.ensureActive()
                    val restored = inputPlan?.let { AndroidKeyboardSettingsRestore.apply(context, it) } ?: 0
                    BackupTypingControls.applyInput(
                        context, controls,
                        applyEmoji = { InputToolPreferences.setEmojiRecommendEnabled(context, it) },
                        applyFilter = HiddenCandidates::setFilterEnabled,
                    )
                    context.toast(context.getString(R.string.i18n_models_backup_keyboard_done,
                        restored + controls.size - if (BackupTypingControls.hasClipboard(controls)) 1 else 0))
                }
                if (RestoreAction.LEARNING_RECORDS in actions) {
                    coroutine.ensureActive()
                    progress?.dismiss()
                    progress = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(fragment.requireContext())
                        .setMessage(context.getString(R.string.i18n_models_backup_learning_records_progress))
                        .setCancelable(true).show()
                    val plan = withContext(Dispatchers.IO) { AndroidLearningDataRestore.plan(inspection) }
                    coroutine.ensureActive()
                    val restored = withContext(Dispatchers.IO) { AndroidLearningDataRestore.apply(context, plan) }
                    context.toast(context.getString(R.string.i18n_models_backup_learning_records_done, restored))
                }
                if (RestoreAction.TELEMETRY in actions) {
                    coroutine.ensureActive()
                    progress?.dismiss()
                    progress = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(fragment.requireContext())
                        .setMessage(context.getString(R.string.i18n_models_backup_telemetry_progress))
                        .setCancelable(true).show()
                    val plan = withContext(Dispatchers.IO) { AndroidInputTelemetryRestore.plan(inspection) }
                    coroutine.ensureActive()
                    val restored = withContext(Dispatchers.IO) { AndroidInputTelemetryRestore.apply(context, plan) }
                    context.toast(context.getString(R.string.i18n_models_backup_telemetry_done, restored))
                }
                if (RestoreAction.CLIPBOARD in actions) {
                    clipboardPlan?.let { AndroidKeyboardSettingsRestore.apply(context, it, clipboard) }
                    BackupTypingControls.applyClipboard(controls)
                }
                if (RestoreAction.APPEARANCE in actions) {
                    val style = withContext(Dispatchers.IO) {
                        if (themes.isNotEmpty()) AndroidThemeBackup.install(themes)
                        if (hasAppearance) AndroidPortableBackup.restoreAppearance(context, inspection) else null
                    }
                    if (themes.isNotEmpty()) org.fcitx.fcitx5.android.data.theme.ThemeManager.refreshThemes()
                    stylePlan?.let { AndroidKeyboardSettingsRestore.apply(context, it, appearance) }
                    style?.let(AndroidPortableBackup::applyFont)
                }
                val dictionary = RestoreAction.DICTIONARY in actions
                val packs = RestoreAction.PACKS in actions
                if (dictionary || packs) withContext(Dispatchers.IO) {
                    AndroidPortableBackup.restoreWords(context, session.reinspect(), dictionary, packs)
                    UserShortcutIndex.reload()
                }
                if (actions.any { it in setOf(RestoreAction.DICTIONARY, RestoreAction.PACKS,
                        RestoreAction.APPEARANCE, RestoreAction.CLIPBOARD) }) {
                    context.toast(context.getString(R.string.backup_selected_done))
                }
                if (RestoreAction.FILES in actions) {
                    coroutine.ensureActive()
                    progress?.dismiss()
                    progress = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(fragment.requireContext())
                        .setMessage(context.getString(R.string.i18n_models_backup_files_progress)).setCancelable(false).show()
                    val restored = AndroidPersonalFileRestore.restore(context, session)
                    context.toast(context.getString(R.string.i18n_models_backup_files_done, restored.files,
                        context.getString(if (restored.cacheCleanupPending) R.string.i18n_models_backup_files_cleanup_pending
                            else R.string.i18n_models_backup_files_rollback_kept)))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (failure: KeyboardSettingsRestore.Failure) {
                context.toast(requireNotNull(failure.message))
            } catch (failure: ToolbarSettingsRestore.Failure) {
                context.toast(requireNotNull(failure.message))
            } catch (_: AndroidPersonalFileRestore.PausedFailure) {
                context.toast(context.getString(R.string.i18n_models_backup_paused))
            } catch (_: AndroidPersonalFileRestore.PauseFailure) {
                context.toast(context.getString(R.string.i18n_models_backup_pause_failed))
            } catch (failure: AndroidPersonalFileRestore.RestartFailure) {
                context.toast(context.getString(if (failure.committed) R.string.i18n_models_backup_restart_committed
                    else R.string.i18n_models_backup_restart_not_committed))
            } catch (_: PersonalFileRestore.Failure) {
                context.toast(context.getString(R.string.i18n_models_backup_personal_failed))
            } catch (missing: BackupChain.Missing) {
                requestedParent = uri to missing.parent
                fragment.context?.toast(context.getString(R.string.backup_select_parent, missing.parent.name))
                runCatching { parentPicker.launch(BackupDocument.request(context)) }.onFailure {
                    fragment.context?.toast(context.getString(R.string.i18n_models_backup_picker_failed))
                }
            } catch (failure: Exception) {
                // 96: classify instead of a bare "restore failed" so the user knows whether the
                // archive came from a newer format, needs another device key, or is damaged.
                // The classifier only looks at exception types and known format markers; it never
                // surfaces the raw message because parser errors can embed payload fragments.
                val kind = org.fcitx.fcitx5.android.data.backup.BackupRestoreFailure.classify(failure)
                fragment.context?.toast(context.getString(org.fcitx.fcitx5.android.data.backup.BackupRestoreFailure.message(kind)))
            } finally {
                dialog?.dismiss(); dialog = null; progress?.dismiss(); progress = null
                val cleanupFailed = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { prepared?.close() }.isFailure
                }
                if (cleanupFailed) fragment.context?.toast(context.getString(R.string.i18n_models_backup_cleanup_failed))
            }
        }
    }

    private fun loading(message: String) {
        progress = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(fragment.requireContext()).setMessage(message)
            .setNegativeButton(context.getString(R.string.i18n_models_cancel)) { _, _ -> operation?.cancel() }.create().also {
                it.setOnCancelListener { operation?.cancel() }
                it.show()
            }
    }

    private suspend fun selectRestoreActions(rows: List<BackupEntry>, hasAppearance: Boolean,
                                           hasClipboard: Boolean, canRestoreFiles: Boolean,
                                           canRestoreToolbar: Boolean, canRestoreCustom: Boolean, canRestoreKeyboard: Boolean,
                                           canRestoreLearningRecords: Boolean,
                                           canRestoreTelemetry: Boolean): Set<RestoreAction> = suspendCancellableCoroutine { continuation ->
        val choices = buildList {
            if (rows.any { it.root == BackupRoot.MY_DICTIONARY })
                add(context.getString(R.string.backup_personal_dictionary) to RestoreAction.DICTIONARY)
            if (rows.any { it.root == BackupRoot.DICT_PACKS })
                add(context.getString(R.string.backup_dictionary_packs) to RestoreAction.PACKS)
            if (hasAppearance) add(context.getString(R.string.backup_appearance) to RestoreAction.APPEARANCE)
            if (hasClipboard) add(context.getString(R.string.backup_clipboard_settings) to RestoreAction.CLIPBOARD)
            if (canRestoreFiles) add(context.getString(R.string.i18n_models_backup_choice_files) to RestoreAction.FILES)
            if (rows.any { it.root == BackupRoot.PINNED_CLIPBOARD }) add(context.getString(R.string.i18n_models_backup_choice_pins) to RestoreAction.PINS)
            if (rows.any { it.root == BackupRoot.PINNED_IMAGES }) add(context.getString(R.string.i18n_models_backup_choice_images) to RestoreAction.IMAGES)
            if (rows.any { it.root == BackupRoot.LEARNING_STATE }) add(context.getString(R.string.i18n_models_backup_choice_learning) to RestoreAction.LEARNING)
            if (canRestoreLearningRecords) add(context.getString(R.string.i18n_models_backup_choice_learning_records) to RestoreAction.LEARNING_RECORDS)
            if (canRestoreTelemetry) add(context.getString(R.string.i18n_models_backup_choice_telemetry) to RestoreAction.TELEMETRY)
            if (canRestoreKeyboard) add(context.getString(R.string.i18n_models_backup_choice_keyboard) to RestoreAction.KEYBOARD)
            if (canRestoreCustom) add(context.getString(R.string.key_custom_title) to RestoreAction.CUSTOM_KEYS)
            if (canRestoreToolbar) add(context.getString(R.string.i18n_models_backup_choice_toolbar) to RestoreAction.TOOLBAR)
        }
        val checked = BooleanArray(choices.size) { true }
        lateinit var choice: AlertDialog
        val builder = org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(fragment.requireContext())
            .setTitle(context.getString(R.string.i18n_models_backup_choice_title))
            .setNegativeButton(context.getString(R.string.i18n_models_cancel), null)
        if (choices.isEmpty()) builder.setMessage(context.getString(R.string.i18n_models_backup_choice_empty))
        else builder.setMultiChoiceItems(choices.map { it.first }.toTypedArray(), checked) { _, index, selected ->
                checked[index] = selected
            }
            .setPositiveButton(context.getString(R.string.backup_restore_selected)) { _, _ ->
                if (continuation.isActive) continuation.resume(choices.indices.filter { checked[it] }
                    .map { choices[it].second }.toSet())
            }
        choice = builder.create()
        choice.setOnDismissListener {
            if (dialog === choice) dialog = null
            if (continuation.isActive) continuation.resume(emptySet())
        }
        continuation.invokeOnCancellation { Handler(Looper.getMainLooper()).post { choice.dismiss() } }
        dialog = choice
        choice.show()

    }


}
