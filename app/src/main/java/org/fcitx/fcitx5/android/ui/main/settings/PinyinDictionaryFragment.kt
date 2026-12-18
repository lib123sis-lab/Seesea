/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import android.app.NotificationChannel
import android.app.NotificationManager
import android.net.Uri
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate
import org.fcitx.fcitx5.android.core.reloadPinyinDict
import org.fcitx.fcitx5.android.data.pinyin.PinyinDictManager
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.pinyin.dict.BuiltinDictionary
import org.fcitx.fcitx5.android.data.pinyin.dict.LibIMEDictionary
import org.fcitx.fcitx5.android.data.pinyin.dict.PinyinDictionary
import org.fcitx.fcitx5.android.ui.common.BaseDynamicListUi
import org.fcitx.fcitx5.android.ui.common.OnItemChangedListener
import org.fcitx.fcitx5.android.ui.common.SettingsGlassDecoration
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.SettingsBlurRoot
import org.fcitx.fcitx5.android.utils.NaiveDustman
import org.fcitx.fcitx5.android.utils.importErrorDialog
import org.fcitx.fcitx5.android.utils.lazyRoute
import org.fcitx.fcitx5.android.utils.notificationManager
import org.fcitx.fcitx5.android.utils.queryFileName
import java.util.concurrent.atomic.AtomicBoolean
import java.util.WeakHashMap

class PinyinDictionaryFragment : Fragment(), OnItemChangedListener<PinyinDictionary> {

    private val args by lazyRoute<SettingsRoute.PinyinDict>()

    /** Canonical base id: strip dates/version suffixes so "zhwiki-20260416" and
     *  "Optional Download Zhwiki" both resolve to the same dictionary. */
    private fun canonicalId(raw: String): String {
        var id = raw.lowercase().removeSuffix(".dict").removeSuffix(".disable")
        id = id.replace(Regex("^optional (download|game) "), "").trim()
        id = id.replace(Regex("[-_ ]?v?\\d{4,8}$"), "")
        id = id.replace(Regex("[-_ ]?v\\d+$"), "")
        return id
    }

    private fun displayDictionaryEntry(x: PinyinDictionary): String {
        val id = canonicalId(x.name)
        val base = when {
            id == "bundled-wusong" -> getString(R.string.i18n_dict_builtin_modern)
            id.startsWith("modern-cn") || id.startsWith("rime") -> getString(R.string.i18n_dict_name_modern)
            id.startsWith("daily-cn") -> getString(R.string.i18n_dict_name_daily)
            id.startsWith("personal-cn") -> getString(R.string.i18n_dict_name_personal)
            id.startsWith("chaizi") -> getString(R.string.i18n_dict_name_chaizi)
            id.startsWith("thuocl") -> getString(R.string.i18n_dict_name_thuocl)
            id.startsWith("music-cn") -> getString(R.string.i18n_dict_name_music)
            id.startsWith("professional-cn") -> getString(R.string.i18n_dict_name_professional)
            id.startsWith("hotwords-cn") -> getString(R.string.i18n_dict_name_hotwords)
            id.startsWith("dialect-cn") -> getString(R.string.i18n_dict_name_dialect)
            id.startsWith("sogou-festival") -> getString(R.string.i18n_dict_name_sogou_festival)
            id.startsWith("sogou-finance") -> getString(R.string.i18n_dict_name_sogou_finance)
            id.startsWith("sogou") -> getString(R.string.i18n_dict_name_sogou_extended)
            id.contains("roco") -> getString(R.string.i18n_dict_name_roco)
            id.contains("pns") -> getString(R.string.i18n_dict_name_pns)
            id.contains("zhwikisource") -> getString(R.string.i18n_dict_name_zhwikisource)
            id.contains("zhwiktionary") -> getString(R.string.i18n_dict_name_zhwiktionary)
            id.contains("zhwiki") -> getString(R.string.i18n_dict_name_zhwiki)
            else -> id.split('-', '_').filter { it.isNotBlank() }
                .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        }
        val bytes = x.file.length()
        val size = when {
            bytes >= 1 shl 20 -> String.format(java.util.Locale.ROOT, "%.1f MiB", bytes / 1048576.0)
            bytes >= 1 shl 10 -> String.format(java.util.Locale.ROOT, "%.1f KiB", bytes / 1024.0)
            else -> "$bytes B"
        }
        val version = versionOf(x.name)
        return buildString {
            append(base).append(" · ").append(size)
            if (version != null) append(" · v").append(version)
        }
    }

    /** Read-only version hint when the pack file name carries one; no download logic here. */
    private fun versionOf(raw: String): String? {
        val match = Regex("(?:^|[-_ ])v?(\\d{6,8})(?:\\D|$)").find(raw.lowercase()) ?: return null
        return match.groupValues[1]
    }


    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var launcher: ActivityResultLauncher<String>

    private val dustman = NaiveDustman<Boolean>()

    private val busy: AtomicBoolean = AtomicBoolean(false)

    private var uiInitialized = false
    private var itemListenerRegistered = false
    private var blurRoot: SettingsBlurRoot? = null
    private var glassDecoration: SettingsGlassDecoration? = null
    private var originalContentBackground: Drawable? = null
    private val originalRowBackgrounds = WeakHashMap<View, Drawable?>()
    private val rowAttachment = object : RecyclerView.OnChildAttachStateChangeListener {
        override fun onChildViewAttachedToWindow(view: View) { updateRowBackground(view) }
        override fun onChildViewDetachedFromWindow(view: View) = Unit
    }

    private fun updateRowBackground(row: View) {
        if (ThemeManager.glassActive) {
            if (!originalRowBackgrounds.containsKey(row)) originalRowBackgrounds[row] = row.background
            row.background = null
        } else if (originalRowBackgrounds.containsKey(row)) {
            row.background = originalRowBackgrounds.remove(row)
        }
    }

    /** Rebuild the decoration when glass, theme or power state changes. */
    fun refreshGlassSurface() {
        if (blurRoot == null || !uiInitialized) return
        val list = ui.listView
        glassDecoration?.let { it.detach(); list.removeItemDecoration(it) }
        glassDecoration = null
        // The sampled backdrop is behind this container. It must be transparent
        // only while glass is enabled; restore its original opaque background otherwise.
        ui.root.background = if (ThemeManager.glassActive) null else originalContentBackground
        for (i in 0 until list.childCount) updateRowBackground(list.getChildAt(i))
        if (ThemeManager.glassActive) {
            glassDecoration = SettingsGlassDecoration(requireContext()).also {
                list.addItemDecoration(it)
                if (isResumed) it.attach(list)
            }
        }
        list.invalidateItemDecorations()
    }

    private val ui: BaseDynamicListUi<PinyinDictionary> by lazy {
        object : BaseDynamicListUi<PinyinDictionary>(
            requireContext(),
            Mode.Custom(),
            PinyinDictManager.listDictionaries(),
            initCheckBox = { entry ->
                if (entry is LibIMEDictionary) {
                    setOnCheckedChangeListener(null)
                    isChecked = entry.isEnabled
                    setOnCheckedChangeListener { _, isChecked ->
                        runCatching { if (isChecked) entry.enable() else entry.disable() }
                            .onFailure { error -> lifecycleScope.launch { context?.importErrorDialog(error) } }
                        ui.updateItem(ui.indexItem(entry), entry)
                    }
                } else {
                    isChecked = true
                    isEnabled = false
                }
            }
        ) {
            init {
                enableUndo = false
                addTouchCallback()
                // since FAB is always shown in this fragment,
                // set shouldShowFab to true to hide it when entering multi select mode
                shouldShowFab = true
                fab.setOnClickListener {
                    launcher.launch("*/*")
                }
                setViewModel(viewModel)
                removable = { e -> e !is BuiltinDictionary }
            }

            override fun updateFAB() {
                // do nothing
            }

            override fun onBindViewHolder(holder: ViewHolder, position: Int) {
                super.onBindViewHolder(holder, position)
                val entry = entries[position]
                if (!multiselect && entry is LibIMEDictionary) {
                    holder.nameText.setOnClickListener {
                        if (childFragmentManager.findFragmentByTag("dictionary-entries") == null)
                            DictionaryEntriesDialog.newInstance(entry.file.name)
                                .show(childFragmentManager, "dictionary-entries")
                    }
                }
            }

            override fun showEntry(x: PinyinDictionary): String = displayDictionaryEntry(x)
        }.also {
            uiInitialized = true
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        createNotificationChannel()
        if (!::launcher.isInitialized) registerLauncher()
        if (!itemListenerRegistered) {
            ui.addOnItemChangedListener(this)
            itemListenerRegistered = true
        }
        resetDustman()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return ui.root
        originalContentBackground = ui.root.background
        ui.listView.addOnChildAttachStateChangeListener(rowAttachment)
        return SettingsBlurRoot(requireContext(), ui.root, ui.listView, compact = false).also {
            blurRoot = it
            refreshGlassSurface()
        }
    }

    override fun onResume() {
        super.onResume()
        blurRoot?.setHostActive(true)
        refreshGlassSurface()
    }

    override fun onPause() {
        blurRoot?.setHostActive(false)
        glassDecoration?.detach()
        super.onPause()
    }

    override fun onDestroyView() {
        blurRoot?.let { root ->
            root.setHostActive(false)
            val list = ui.listView
            glassDecoration?.let { it.detach(); list.removeItemDecoration(it) }
            glassDecoration = null
            list.removeOnChildAttachStateChangeListener(rowAttachment)
            originalRowBackgrounds.forEach { (row, background) -> row.background = background }
            originalRowBackgrounds.clear()
            ui.root.background = originalContentBackground
            originalContentBackground = null
            root.removeView(ui.root)
        }
        blurRoot = null
        super.onDestroyView()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        childFragmentManager.setFragmentResultListener("dictionary-editor-updated", viewLifecycleOwner) { _, _ ->
            viewLifecycleOwner.lifecycleScope.launch {
                val fresh = withContext(Dispatchers.IO) { PinyinDictManager.listDictionaries() }
                fresh.forEach { item ->
                    val index = ui.entries.indexOfFirst { it.name == item.name }
                    if (index >= 0) ui.updateItem(index, item) else ui.addItem(item = item)
                }
                resetDustman()
            }
        }
        args.uri?.let { importFromUri(Uri.parse(it)) }
        super.onViewCreated(view, savedInstanceState)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getText(R.string.pinyin_dict),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = CHANNEL_ID }
            requireContext().notificationManager.createNotificationChannel(channel)
        }
    }

    private fun registerLauncher() {
        launcher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null)
                importFromUri(uri)
        }
    }

    private fun importFromUri(uri: Uri) {
        val ctx = requireContext()
        val cr = ctx.contentResolver
        val nm = ctx.notificationManager
        lifecycleScope.launch(NonCancellable + Dispatchers.IO) {
            val id = IMPORT_ID++
            val fileName = cr.queryFileName(uri) ?: return@launch
            val isArchive = fileName.endsWith(".zip")
            if (!isArchive && PinyinDictionary.Type.fromFileName(fileName) == null) {
                ctx.importErrorDialog(R.string.invalid_dict)
                return@launch
            }
            val entryName = fileName.substringBeforeLast('.')
            if (!isArchive && ui.entries.any { it.name == entryName }) {
                ctx.importErrorDialog(R.string.dict_already_exists)
                return@launch
            }
            NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_baseline_library_books_24)
                .setContentTitle(getString(R.string.pinyin_dict))
                .setContentText("${getString(R.string.importing)} $entryName")
                .setOngoing(true)
                .setProgress(100, 0, true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build().let { nm.notify(id, it) }
            try {
                val inputStream = cr.openInputStream(uri)!!
                if (isArchive) {
                    val result = PinyinDictManager.importArchive(inputStream, fileName)
                    withContext(Dispatchers.Main) {
                        result.imported.forEach { ui.addItem(item = it) }
                        showConversionResults(result.imported)
                        if (result.failures.isNotEmpty()) ctx.importErrorDialog(java.io.IOException(
                            getString(R.string.i18n_dict_import_partial, result.imported.size, result.failures.joinToString("\n"))))
                    }
                } else {
                    val imported = PinyinDictManager.importFromInputStream(inputStream, fileName).getOrThrow()
                    withContext(Dispatchers.Main) {
                        ui.addItem(item = imported)
                        showConversionResults(listOf(imported))
                    }
                }
            } catch (e: Exception) {
                ctx.importErrorDialog(e)
            }
            nm.cancel(id)
        }
    }

    private fun showConversionResults(imported: List<LibIMEDictionary>) {
        if (!isAdded) return
        val summaries = imported.mapNotNull { dictionary ->
            dictionary.conversionAudit?.let { audit ->
                buildString {
                    append(getString(R.string.i18n_dict_conversion_imported, dictionary.name, audit.importedEntries))
                    if (audit.duplicateEntries > 0) append(getString(R.string.i18n_dict_conversion_duplicates, audit.duplicateEntries))
                    if (audit.omittedEntries > 0) {
                        append(getString(R.string.i18n_dict_conversion_omitted, audit.omittedEntries))
                        append(getString(R.string.i18n_dict_conversion_examples, audit.omittedExamples.joinToString(getString(R.string.i18n_dict_list_separator))))
                    }
                }
            }
        }
        if (summaries.isNotEmpty()) {
            org.fcitx.fcitx5.android.ui.common.glassDialogBuilder(requireContext())
                .setTitle(R.string.i18n_dict_conversion_title)
                .setMessage(summaries.joinToString("\n\n") + getString(R.string.i18n_dict_conversion_suffix))
                .setPositiveButton(android.R.string.ok, null).show()
        }
    }

    private fun reloadDict() {
        if (!dustman.dirty) return
        resetDustman()
        // Save the reference to NotificationManager, because reloadDict() could be called
        // right before the Fragment detached from Activity, and at the time reload completes,
        // Fragment is no longer attached to a Context, thus unable to cancel the notification.
        val nm = requireContext().notificationManager
        lifecycleScope.launch(NonCancellable + Dispatchers.IO) {
            if (busy.compareAndSet(false, true)) {
                val id = RELOAD_ID++
                NotificationCompat.Builder(requireContext(), CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_baseline_library_books_24)
                    .setContentTitle(getString(R.string.pinyin_dict))
                    .setContentText(getString(R.string.reloading))
                    .setOngoing(true)
                    .setProgress(100, 0, true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .build().let { nm.notify(id, it) }
                viewModel.fcitx.runOnReady {
                    reloadPinyinDict()
                }
                nm.cancel(id)
                busy.set(false)
            }
        }
    }

    private fun resetDustman() {
        dustman.reset(ui.entries.mapNotNull { it as? LibIMEDictionary }
            .associate { it.name to it.isEnabled })
    }

    override fun onItemAdded(idx: Int, item: PinyinDictionary) {
        item as LibIMEDictionary
        dustman.addOrUpdate(item.name, item.isEnabled)
    }

    override fun onItemRemoved(idx: Int, item: PinyinDictionary) {
        item as LibIMEDictionary
        runCatching {
            PersonalRestoreWriteGate.APP.withWriter {
                check(item.file.delete()) { getString(R.string.i18n_dict_delete_personal_error) }
            }
        }.onSuccess { dustman.remove(item.name) }.onFailure {
            ui.addItem(idx.coerceAtMost(ui.entries.size), item)
            val error = it
            lifecycleScope.launch { context?.importErrorDialog(error) }
        }
    }

    override fun onItemRemovedBatch(indexed: List<Pair<Int, PinyinDictionary>>) {
        batchRemove(indexed)
    }

    override fun onItemUpdated(idx: Int, old: PinyinDictionary, new: PinyinDictionary) {
        new as LibIMEDictionary
        dustman.addOrUpdate(new.name, new.isEnabled)
    }

    override fun onStart() {
        super.onStart()
        if (uiInitialized) {
            viewModel.enableToolbarEditButton(ui.entries.isNotEmpty()) {
                ui.enterMultiSelect(requireActivity().onBackPressedDispatcher)
            }
        }
    }

    override fun onStop() {
        reloadDict()
        viewModel.disableToolbarEditButton()
        if (uiInitialized) {
            ui.exitMultiSelect()
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (uiInitialized) {
            ui.removeItemChangedListener()
            itemListenerRegistered = false
        }
        super.onDestroy()
    }

    companion object {
        private var RELOAD_ID = 0
        private var IMPORT_ID = 0
        const val CHANNEL_ID = "pinyin_dict"
    }
}
