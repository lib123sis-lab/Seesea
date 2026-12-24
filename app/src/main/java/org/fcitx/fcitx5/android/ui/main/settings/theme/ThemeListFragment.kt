/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.net.Uri
import android.widget.TextView
import android.widget.LinearLayout
import org.fcitx.fcitx5.android.ui.main.CropImageActivity
import org.fcitx.fcitx5.android.data.theme.CandidateBarBackgroundStore
import org.fcitx.fcitx5.android.ui.common.ErrorPresenter
import android.os.Build
import org.fcitx.fcitx5.android.ui.main.settings.showSettingsActions
import android.os.Bundle
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.Keep
import androidx.lifecycle.lifecycleScope
import org.fcitx.fcitx5.android.utils.settingsNavigationSource
import androidx.core.os.bundleOf
import org.fcitx.fcitx5.android.data.theme.ThemePrefs.PenguinAppearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.PenguinTheme
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeFilesManager
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import org.fcitx.fcitx5.android.ui.common.withLoadingDialog
import org.fcitx.fcitx5.android.ui.main.settings.GlassDynamicListFragment
import org.fcitx.fcitx5.android.utils.applyNavBarInsetsBottomPadding
import org.fcitx.fcitx5.android.utils.importErrorDialog
import org.fcitx.fcitx5.android.utils.queryFileName
import org.fcitx.fcitx5.android.utils.toast
import java.util.UUID

/** The category and its gallery share the existing preview, apply and custom editor flows. */
class ThemeListFragment : GlassDynamicListFragment() {

    private lateinit var imageLauncher: ActivityResultLauncher<Theme.Custom?>

    private lateinit var importLauncher: ActivityResultLauncher<String>

    private lateinit var exportLauncher: ActivityResultLauncher<String>

    private lateinit var themeListAdapter: ThemeListAdapter

    private var followSystemDayNightTheme by ThemeManager.prefs.followSystemDayNightTheme

    private var beingExported: Theme.Custom? = null

    private val section: GallerySection?
        get() = GallerySection.values().firstOrNull { it.name == arguments?.getString("themeSection") }

    private fun openSection(target: GallerySection) {
        val nav = settingsNavigationSource() ?: return
        val destination = nav.currentDestination ?: return
        nav.navigate(destination.id, bundleOf("themeSection" to target.name), org.fcitx.fcitx5.android.utils.settingsMotion)
    }

    // The gallery is a standalone destination. Persist its changes for the pre-unlock keyboard
    // even when Android keeps the settings process alive until shutdown.
    override fun onStop() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            ThemeManager.syncToDeviceEncryptedStorage()
        }
        super.onStop()
    }

    private fun chooseAppearance(mode: PenguinAppearance) {
        ThemeManager.setAppearance(mode)
        updateSelectedThemes()
    }

    @Keep
    private val onThemeChangeListener = ThemeManager.OnThemeChangeListener {
        lifecycleScope.launch {
            updateSelectedThemes(it)
        }
    }

    private var pendingImageChange: CandidateBarBackgroundStore.ImageChange? = null
    private val pickBackground = registerForActivityResult(CropImageActivity.CropContract()) { crop ->
        val operation = pendingImageChange
        pendingImageChange = null
        if (crop !is CropImageActivity.CropResult.Success) return@registerForActivityResult
        if (operation == null) {
            crop.file.delete()
            return@registerForActivityResult
        }
        val appContext = requireContext().applicationContext
        lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    runCatching { CandidateBarBackgroundStore.save(appContext, Uri.fromFile(crop.file), operation) }
                }
            } finally {
                crop.file.delete()
            }
            if (!isAdded || !CandidateBarBackgroundStore.isCurrentImageChange(operation)) return@launch
            refreshBackgroundSummary()
            if (result.isFailure || result.getOrNull() == true)
                ErrorPresenter.toast(
                    requireContext(),
                    if (result.isSuccess) R.string.i18n_models_kb_background_saved
                    else R.string.i18n_models_kb_background_failed
                )
        }
    }

    private var overview: GalleryOverview? = null
    private var imageLabel: TextView? = null

    private fun refreshBackgroundSummary() {
        val present = CandidateBarBackgroundStore.hasImage(requireContext())
        imageLabel?.setText(if (present) R.string.i18n_models_kb_background_present
            else R.string.i18n_models_kb_background_default)
    }

    private fun chooseCandidateImage() {
        requireContext().showSettingsActions(
            getString(R.string.i18n_models_kb_background),
            listOf(getString(R.string.i18n_models_kb_choose_image), getString(R.string.i18n_models_kb_restore_default))
        ) { which ->
            if (which == 0) {
                pendingImageChange = CandidateBarBackgroundStore.beginImageChange(requireContext())
                pickBackground.launch(CropImageActivity.CropOption.New(2048, 2048, candidateBar = true))
            } else {
                CandidateBarBackgroundStore.reset(requireContext())
                refreshBackgroundSummary()
            }
        }
    }

    private fun LinearLayout.candidateImageControls() {
        if (Build.VERSION.SDK_INT >= 31) {
            val glass = ThemeManager.prefs.glassEnabled
            val toggle = androidx.appcompat.widget.SwitchCompat(context).apply {
                id = R.id.keyboard_glass_switch
                val inset = (16 * resources.displayMetrics.density).toInt()
                minimumHeight = inset * 3
                setPadding(inset, 0, inset, 0)
                setText(R.string.glass_enabled)
                setTextColor(context.getColor(R.color.settings_text))
                textSize = 16f
                isChecked = glass.getValue()
                setOnCheckedChangeListener { _, checked ->
                    glass.setValue(checked)
                    post { if (isAttachedToWindow) themeListAdapter.notifyDataSetChanged() }
                }
            }
            addView(toggle, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        refreshBackgroundSummary()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingImageChange?.let {
            outState.putString("candidate-image-id", it.id)
            outState.putLong("candidate-image-generation", it.generation)
            outState.putString("candidate-image-process", it.process)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.let { state ->
            val id = state.getString("candidate-image-id")
            val process = state.getString("candidate-image-process")
            if (id != null && process != null) {
                val saved = CandidateBarBackgroundStore.ImageChange(id, state.getLong("candidate-image-generation"), process)
                pendingImageChange = CandidateBarBackgroundStore.restoreImageChange(requireContext(), saved)
            }
        }


        imageLauncher = registerForActivityResult(CustomThemeActivity.Contract()) { result ->
            if (result == null) return@registerForActivityResult
            when (result) {
                is CustomThemeActivity.BackgroundResult.Created -> {
                    val theme = result.theme
                    ThemeManager.saveTheme(theme)
                    if (!followSystemDayNightTheme) {
                        ThemeManager.setNormalModeTheme(theme)
                    }
                    updateSelectedThemes()
                }
                is CustomThemeActivity.BackgroundResult.Deleted -> {
                    ThemeManager.deleteTheme(result.name)
                    updateSelectedThemes()
                }
                is CustomThemeActivity.BackgroundResult.Updated -> {
                    ThemeManager.saveTheme(result.theme)
                    updateSelectedThemes()
                }
            }
        }
        importLauncher =
            registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                if (uri == null) return@registerForActivityResult
                val ctx = requireContext()
                val cr = ctx.contentResolver
                lifecycleScope.withLoadingDialog(ctx) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        val name = cr.queryFileName(uri) ?: return@withContext
                        val ext = name.substringAfterLast('.')
                        if (ext != "zip") {
                            ctx.importErrorDialog(R.string.exception_theme_filename, ext)
                            return@withContext
                        }
                        try {
                            val inputStream = cr.openInputStream(uri)!!
                            val (_, _, migrated) = ThemeFilesManager.importTheme(inputStream).getOrThrow()
                            ThemeManager.refreshThemes()
                            withContext(Dispatchers.Main) {
                                updateSelectedThemes()
                                if (migrated) {
                                    ctx.toast(R.string.theme_migrated)
                                }
                            }
                        } catch (e: Exception) {
                            ctx.importErrorDialog(e)
                        }
                    }
                }
            }
        exportLauncher =
            registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                if (uri == null) return@registerForActivityResult
                val ctx = requireContext()
                val exported = beingExported ?: return@registerForActivityResult
                beingExported = null
                lifecycleScope.withLoadingDialog(requireContext()) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        try {
                            val outputStream = ctx.contentResolver.openOutputStream(uri)!!
                            ThemeFilesManager.exportTheme(exported, outputStream).getOrThrow()
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                ctx.toast(e)
                            }
                        }
                    }
                }
            }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        if (section == null) {
            val root = GalleryOverview(requireContext())
            overview = root
            updateSelectedThemes()
            ThemeManager.addOnChangedListener(onThemeChangeListener)
            return root
        }
        themeListAdapter = object : ThemeListAdapter() {
            override fun onAddNewTheme() = addTheme()
            override fun onSelectTheme(theme: Theme) = previewTheme(theme)
            override fun onSelectCharacter(light: Theme, dark: Theme) =
                previewTheme(characterVariant(light, dark))
            override fun onEditTheme(theme: Theme.Custom) = editTheme(theme)
            override fun onExportTheme(theme: Theme.Custom) = exportTheme(theme)
            override fun onLongPressTheme(theme: Theme) = showThemeActions(theme)
        }
        // Built-in sections have no dependency on user JSON files.
        if (section == GallerySection.Custom) ThemeManager.refreshThemes()
        updateSelectedThemes()
        ThemeManager.addOnChangedListener(onThemeChangeListener)
        return ResponsiveThemeListView(requireContext()).apply {
            adapter = themeListAdapter
            applyNavBarInsetsBottomPadding()
        }
    }

    /**
     * The one character card holds both variants; apply the one that matches the current day/night
     * state so tapping never silently switches the user into the other mode.
     */
    private fun characterVariant(light: Theme, dark: Theme): Theme =
        if (ThemeManager.previewDark) dark else light

    private fun galleryRows(): List<ThemeListAdapter.Item> {
        val all = ThemeManager.getAllThemes()
        val custom = all.filterIsInstance<Theme.Custom>().distinctBy { it.name }
        val monet = all.filterIsInstance<Theme.Monet>().sortedBy { if (it.isDark) 1 else 0 }
        val gradients = ThemeManager.GradientThemes
        val scenery = ThemeManager.SceneryThemes
        val landmarks = ThemeManager.LandmarkThemes
        val universe = ThemeManager.UniverseThemes
        val characters = listOf(
            PenguinTheme.Light to PenguinTheme.Dark,
        )
        val characterNames = characters.flatMap { listOf(it.first.name, it.second.name) }.toSet()
        // Theme names are stable ids (they are what the preference stores), so the label is looked
        // up by id and can stay localised without changing a saved theme's identity.
        val presetOrder = listOf(
            "MaterialLight", "MaterialDark",
            "PixelLight", "PixelDark",
            "NordLight", "NordDark",
            "DeepBlue", "Monokai", "AMOLEDBlack"
        )
        val presets = all
            .filterIsInstance<Theme.Builtin>()
            // gradient presets have their own two groups below, never the "presets" group
            .filter { it.name !in characterNames && it !in gradients && it !in scenery && it !in landmarks && it !in universe }
            .sortedWith(
                compareBy(
                    { presetOrder.indexOf(it.name).let { index -> if (index < 0) presetOrder.size else index } },
                    { it.name }
                )
            )

        return buildList {
            fun header(id: Int) { add(ThemeListAdapter.Item.Header(getString(id))) }
            fun cards(themes: List<Theme>) {
                themes.forEach { theme ->
                    val label = if (theme is Theme.Monet) {
                        getString(if (theme.isDark) R.string.theme_gallery_dark else R.string.theme_gallery_light)
                    } else ThemeLabels.of(requireContext(), theme)
                    add(ThemeListAdapter.Item.Card(theme, label))
                }
            }
            when (section) {
                GallerySection.Custom -> {
                    add(ThemeListAdapter.Item.AddNew)
                    if (custom.isNotEmpty()) {
                        header(R.string.theme_group_my_themes)
                        custom.forEachIndexed { index, theme ->
                            add(ThemeListAdapter.Item.Card(theme, getString(R.string.theme_custom_name, index + 1)))
                        }
                    }
                }
                GallerySection.Characters -> {
                    header(R.string.theme_group_characters)
                    add(ThemeListAdapter.Item.Feature(PenguinTheme.Light, PenguinTheme.Dark))
                }
                GallerySection.Classic -> {
                    header(GallerySection.Classic.title)
                    cards(presets)
                    header(R.string.theme_gallery_dynamic)
                    cards(monet)
                }
                GallerySection.Places -> {
                    header(R.string.theme_group_nature)
                    cards(scenery)
                    header(R.string.theme_group_landmarks)
                    cards(landmarks)
                }
                GallerySection.Universe -> {
                    header(R.string.theme_group_solar)
                    cards(ThemeManager.SolarThemes)
                    header(R.string.theme_group_zodiac)
                    cards(ThemeManager.ZodiacThemes)
                }
                GallerySection.Gradient -> {
                    header(R.string.theme_gallery_light)
                    cards(gradients.filterNot { it.isDark })
                    header(R.string.theme_gallery_dark)
                    cards(gradients.filter { it.isDark })
                }
                null -> Unit
            }
        }
    }

    private fun updateSelectedThemes(activeTheme: Theme? = null) {
        if (section == null) {
            val root = overview ?: return
            root.populate(::chooseAppearance, { navigateWithAnim(SettingsRoute.FontLibrary) },
                ::chooseCandidateImage, { imageLabel = it }, { candidateImageControls() },
                ::openSection)
            return
        }
        val active = activeTheme ?: ThemeManager.activeTheme
        var light: Theme? = null
        var dark: Theme? = null
        if (followSystemDayNightTheme && !ThemeManager.isCharacter(active) &&
            ThemeManager.prefs.appearanceFamily.getValue().isEmpty()
        ) {
            light = ThemeManager.prefs.lightModeTheme.getValue()
            dark = ThemeManager.prefs.darkModeTheme.getValue()
        }
        themeListAdapter.submit(galleryRows(), active, light, dark)
    }

    /**
     * Opens the throw-away preview for a tapped card. Nothing is persisted here: cancelling or
     * backing out of [ThemePreviewDialog] leaves the active theme untouched, and only its "Apply"
     * action calls [applyTheme] (M-53).
     */
    private fun previewTheme(theme: Theme) {
        // Personal themes are stored under a stable id (a UUID or Monet#hex), never a display
        // name. Use the same numbered label as the gallery card so the preview does not leak it.
        val label = (theme as? Theme.Custom)?.let { ThemeLabels.custom(requireContext(), it) }
        ThemePreviewDialog.show(this, theme, label)
    }

    /**
     * Persists the theme chosen in the preview dialog. This is the only place the gallery writes
     * theme preferences; applying takes effect immediately.
     */
    fun applyTheme(theme: Theme) {
        val previous = ThemeManager.appearanceMode
        ThemeManager.setNormalModeTheme(theme)
        if (ThemeManager.isCharacter(theme)) {
            // Character mode is stored separately from the ordinary day/night switch.
            // Keep Auto when changing families.
            val mode = when {
                previous == PenguinAppearance.Auto -> PenguinAppearance.Auto
                theme.isDark -> PenguinAppearance.Dark
                else -> PenguinAppearance.Light
            }
            if (ThemeManager.appearanceMode != mode) ThemeManager.setAppearance(mode)
        }
        updateSelectedThemes()
    }

    private fun addTheme() {
        val ctx = requireContext()
        val actions = arrayOf(
            getString(if (android.os.Build.VERSION.SDK_INT >= 28) R.string.theme_media_new else R.string.photo_new),
            getString(R.string.import_from_file),
            getString(R.string.duplicate_builtin_theme)
        )
        ctx.showSettingsActions(getString(R.string.new_theme), actions.toList()) { i ->
            when (i) {
                0 -> imageLauncher.launch(null)
                1 -> importLauncher.launch("application/zip")
                2 -> {
                    val view = ResponsiveThemeListView(ctx).apply {
                        // force the dialog's custom panel to grow
                        minimumHeight = Int.MAX_VALUE
                    }
                    val dialog = materialDialogBuilder(ctx)
                        .setTitle(getString(R.string.duplicate_builtin_theme).removeSuffix("…"))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setView(view)
                        .create()
                    // A duplicated theme becomes a solid Theme.Custom and would lose the
                    // background (gradient or photo), so keep those built-ins out of this picker.
                    view.adapter = object :
                        SimpleThemeListAdapter<Theme.Builtin>(
                            ThemeManager.BuiltinThemes.filter {
                                it !in ThemeManager.GradientThemes &&
                                    it !in ThemeManager.SceneryThemes &&
                                    it !in ThemeManager.LandmarkThemes &&
                                    it !in ThemeManager.UniverseThemes
                            }
                        ) {
                        override fun onClick(theme: Theme.Builtin) {
                            val newTheme = theme.deriveCustomNoBackground(UUID.randomUUID().toString())
                            dialog.dismiss()
                            imageLauncher.launch(newTheme)
                        }
                    }
                    dialog.show()
                }
            }
        }
    }

    private fun editTheme(theme: Theme.Custom) {
        imageLauncher.launch(theme)
    }

    private fun exportTheme(theme: Theme.Custom) {
        beingExported = theme
        exportLauncher.launch(ThemeLabels.custom(requireContext(), theme) + ".zip")
    }

    private fun showThemeActions(theme: Theme) {
        val ctx = requireContext()
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (theme is Theme.Custom) {
            actions += getString(R.string.edit_theme) to { editTheme(theme) }
            actions += getString(R.string.export) to { exportTheme(theme) }
        } else {
            actions += getString(R.string.theme_customize) to { customizeTheme(theme) }
        }
        ctx.showSettingsActions(
            ThemeLabels.of(ctx, theme),
            actions.map { it.first }
        ) { index ->
            actions[index].second()
        }
    }

    /**
     * Long-press "customize": a personal theme is derived from the tile but is NOT persisted here.
     * The editor only hands it back on OK ([CustomThemeActivity.BackgroundResult.Updated]); backing
     * out returns null and [imageLauncher]'s handler saves nothing, so cancel never writes a theme.
     */
    private fun customizeTheme(theme: Theme) {
        val ctx = requireContext()
        val copy = when (theme) {
            is Theme.Builtin -> theme.deriveCustomNoBackground(UUID.randomUUID().toString())
            is Theme.Monet -> theme.toCustom()
            is Theme.Custom -> {
                // Editing a personal theme keeps its background; duplication from it is not offered
                // because the background files would be shared between the two themes.
                editTheme(theme)
                return
            }
            is Theme.Runtime -> {
                customizeTheme(theme.source)
                return
            }
        }
        val hasArtwork = theme is Theme.Builtin && (theme.gradientColors?.size ?: 0) >= 2
        if (!hasArtwork) {
            imageLauncher.launch(copy)
            return
        }
        // Gradients are rendered by the builtin theme; a Theme.Custom stores
        // colors only, so say that out loud instead of silently dropping the artwork.
        materialDialogBuilder(ctx)
            .setTitle(R.string.theme_customize)
            .setMessage(R.string.theme_customize_backdrop_warning)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> imageLauncher.launch(copy) }
            .show()
    }

    override fun onDestroyView() {
        overview = null
        imageLabel = null
        ThemeManager.removeOnChangedListener(onThemeChangeListener)
        super.onDestroyView()
    }
}
