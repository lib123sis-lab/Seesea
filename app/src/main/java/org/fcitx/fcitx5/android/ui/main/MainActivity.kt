/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.PowerManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.async
import android.view.Menu
import android.view.MenuItem
import com.google.android.material.button.MaterialButton
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.color.MaterialColors
import androidx.appcompat.graphics.drawable.DrawerArrowDrawable
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.forEach
import androidx.core.view.updateLayoutParams
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.fragment.NavHostFragment
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.databinding.ActivityMainBinding
import org.fcitx.fcitx5.android.ui.main.settings.AppLanguage
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.setup.SetupActivity
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import androidx.lifecycle.Lifecycle
import org.fcitx.fcitx5.android.utils.Const
import org.fcitx.fcitx5.android.utils.item
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import org.fcitx.fcitx5.android.utils.parcelable
import org.fcitx.fcitx5.android.utils.startActivity
import splitties.resources.styledColor
import splitties.views.topPadding

class MainActivity : AppCompatActivity() {
    // Decode once per settings window, shared by the home cover and section badge.
    internal var presetName: String? = null
        private set
    internal var presetArt: kotlinx.coroutines.Deferred<android.graphics.Bitmap?>? = null
        private set

    private val viewModel: MainViewModel by viewModels()

    private lateinit var navController: NavController
    private lateinit var binding: ActivityMainBinding

    // Recursively covers the index, secondary screens and the theme pager pages.
    // Every drawable shares one small original bitmap; rows never decode artwork.
    private val settingsBackgroundCallbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentStarted(fm: FragmentManager, f: Fragment) {
            if (f !is androidx.preference.PreferenceDialogFragmentCompat ||
                !SettingsPalette.isTablet(this@MainActivity)) return
            val window = f.dialog?.window ?: return
            val density = resources.displayMetrics.density
            val available = resources.configuration.screenWidthDp
            window.setLayout((minOf(560, available - 48) * density).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?) {
            if (f !is DialogFragment) applySettingsBackground(v)
        }
    }

    internal fun applySettingsBackground(view: View) {
        val surface = settingsSurface()
        val tablet = SettingsPalette.isTablet(this)
        // Keep gutters and system-bar edges at the same surface tone across a glass toggle.
        // Only the masked cards need a blur target.
        if (!tablet) {
            val background = android.graphics.drawable.ColorDrawable(surface)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && view is SettingsBlurRoot) view.setBackdrop(background, ThemeManager.glassActive) else view.background = background
            return
        }
        // A quiet, theme-colored backdrop gives translucent cards something to reveal.
        // This is in-app color layering, not a capture or blur of other windows.
        val primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, surface)
        val secondary = run {
            val theme = ThemeManager.activeTheme
            val stop = (theme as? org.fcitx.fcitx5.android.data.theme.Theme.Builtin)?.gradientColors?.lastOrNull()
            androidx.core.graphics.ColorUtils.setAlphaComponent(stop ?: theme.backgroundColor, 255)
        }
        val tint = !ThemeManager.isCharacter() && ThemeManager.activeTheme.name != "AMOLEDBlack"
        val background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                androidx.core.graphics.ColorUtils.blendARGB(surface, primary, if (tint) .055f else .025f),
                surface,
                androidx.core.graphics.ColorUtils.blendARGB(surface, secondary, if (tint) .085f else .015f)
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && view is SettingsBlurRoot) view.setBackdrop(background, ThemeManager.glassActive) else view.background = background
    }

    private var renderedGlass: Boolean? = null

    private fun refreshSettingsBackground() {
        if (!::binding.isInitialized) return
        // Palette changes recreate this activity. New destinations bind their own background.
        val glass = ThemeManager.glassActive
        if (renderedGlass == glass) return
        renderedGlass = glass
        applySettingsBackground(binding.navHostFragment)
        fun refresh(manager: FragmentManager) {
            manager.fragments.forEach { fragment ->
                if (fragment !is DialogFragment) fragment.view?.let(::applySettingsBackground)
                if (fragment is org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment) fragment.refreshGlassSurface()
                if (fragment is org.fcitx.fcitx5.android.ui.main.settings.ProgressFragment) fragment.refreshGlassSurface()
                if (fragment is org.fcitx.fcitx5.android.ui.main.settings.GlassDynamicListFragment) fragment.refreshGlassSurface()
                refresh(fragment.childFragmentManager)
            }
        }
        refresh(supportFragmentManager)
    }

    private val appearancePreferences by lazy { PreferenceManager.getDefaultSharedPreferences(this) }
    private val appearancePreferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            "penguin_appearance", "penguin_theme_enabled", "mascot_theme", "glass_enabled",
            "original_theme_appearance" -> scheduleAppearance()
        }
    }
    private val appearanceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = updateAppearance()
    }
    // SharedPreferences listener order is unspecified: MainActivity may run before
    // ThemeManager resolves activeTheme, so compare styles against the resolved theme.
    private val themeChangeListener = ThemeManager.OnThemeChangeListener { scheduleAppearance() }

    private fun scheduleAppearance() {
        if (::binding.isInitialized && !isFinishing && !isDestroyed) {
            binding.root.removeCallbacks(applyAppearanceRunnable)
            binding.root.post(applyAppearanceRunnable)
        }
    }
    private val applyAppearanceRunnable = Runnable {
        if (!isFinishing && !isDestroyed &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) updateAppearance()
    }
    private var appearanceReceiverRegistered = false
    private var appliedCharacterStyle = 0
    private fun settingsSurface() = MaterialColors.getColor(this,
        com.google.android.material.R.attr.colorSurface, ContextCompat.getColor(this, R.color.settings_background))

    private var appliedPalette: SettingsPalette? = null
    private var pendingThemeRecreate = false

    private fun isImeVisible(): Boolean =
        ::binding.isInitialized &&
            ViewCompat.getRootWindowInsets(binding.root)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    private fun battleCatSettingsStyle(dark: Boolean): Int =
        org.fcitx.fcitx5.android.data.theme.CharacterSettingsTheme.style(
            org.fcitx.fcitx5.android.data.theme.ThemeManager.activeTheme, dark)

    private fun updateAppearance() {
        // Follow the keyboard's resolved system, power and per-family overrides.
        val dark = ThemeManager.activeTheme.isDark
        val mode = if (dark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        if (delegate.localNightMode != mode) {
            delegate.localNightMode = mode
            // AppCompat schedules recreation for a live day/night transition.
            if (::binding.isInitialized) return
        }
        val imeVisible = isImeVisible()
        if (::binding.isInitialized && (battleCatSettingsStyle(dark) != appliedCharacterStyle ||
                appliedPalette != SettingsPalette.resolve(ThemeManager.activeTheme, dark, SettingsPalette.isTablet(this)))) {
            if (imeVisible) {
                // The IME theme picker previews themes while the keyboard is up. Recreating the
                // activity here would hide the IME and dismiss the picker, so defer it until the
                // keyboard goes away and refresh what can be refreshed in place.
                pendingThemeRecreate = true
                refreshSettingsBackground()
                return
            }
            recreate()
            return
        }
        refreshSettingsBackground()
    }

    override fun onStart() {
        super.onStart()
        appearancePreferences.registerOnSharedPreferenceChangeListener(appearancePreferenceListener)
        ThemeManager.addOnChangedListener(themeChangeListener)
        ContextCompat.registerReceiver(this, appearanceReceiver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        appearanceReceiverRegistered = true
        updateAppearance()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_FcitxSettingsTheme)
        updateAppearance()
        appliedCharacterStyle = battleCatSettingsStyle(delegate.localNightMode == AppCompatDelegate.MODE_NIGHT_YES)
        if (appliedCharacterStyle != 0) setTheme(appliedCharacterStyle)
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(UpdatePrompt(this))
        if (SettingsPalette.isTablet(this)) {
            val active = ThemeManager.activeTheme
            val asset = (active as? org.fcitx.fcitx5.android.data.theme.Theme.Builtin)?.backgroundAsset
            if (asset != null) {
                presetName = active.name
                val target = resources.displayMetrics.widthPixels.coerceAtMost(1280)
                val panorama = active.name == "Halley" || ThemeManager.ZodiacThemes.any { it.name == active.name }
                presetArt = lifecycleScope.async(kotlinx.coroutines.Dispatchers.IO) {
                    if (panorama) org.fcitx.fcitx5.android.data.theme.ThemeSceneryBackdrop.previewBitmap(asset)
                    else loadCover(applicationContext, asset, null, target)
                }
            }
        }
        appliedPalette = SettingsPalette.resolve(ThemeManager.activeTheme,
            delegate.localNightMode == AppCompatDelegate.MODE_NIGHT_YES, SettingsPalette.isTablet(this)).also {
            it.applyTo(this, appliedCharacterStyle)
        }
        enableEdgeToEdge()
        supportFragmentManager.registerFragmentLifecycleCallbacks(settingsBackgroundCallbacks, true)
        binding = ActivityMainBinding.inflate(layoutInflater)
        renderedGlass = ThemeManager.glassActive
        applySettingsBackground(binding.navHostFragment)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, windowInsets ->
            if (!windowInsets.isVisible(WindowInsetsCompat.Type.ime()) && pendingThemeRecreate) {
                pendingThemeRecreate = false
                scheduleAppearance()
            }
            val statusBars = windowInsets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val margins = binding.root.layoutParams as ViewGroup.MarginLayoutParams
            if (margins.leftMargin != navBars.left || margins.rightMargin != navBars.right) {
                binding.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    leftMargin = navBars.left
                    rightMargin = navBars.right
                }
            }
            if (binding.toolbar.paddingTop != statusBars.top) binding.toolbar.topPadding = statusBars.top
            val inset = if (binding.toolbar.visibility == View.GONE) statusBars.top else 0
            if (binding.navHostFragment.paddingTop != inset) binding.navHostFragment.topPadding = inset
            windowInsets
        }
        val surface = settingsSurface()
        binding.root.setBackgroundColor(surface)
        binding.toolbar.setBackgroundColor(surface)
        binding.toolbar.setTitleTextAppearance(this, R.style.ToolbarTitleText)
        binding.toolbar.setTitleTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, ContextCompat.getColor(this, R.color.settings_text)))
        setContentView(binding.root)
        SettingsAppearanceTypeface(binding.root)
        val backArrow = DrawerArrowDrawable(this).apply { progress = 1f; color = MaterialColors.getColor(this@MainActivity, com.google.android.material.R.attr.colorOnSurface, ContextCompat.getColor(this@MainActivity, R.color.settings_text)) }
        // show menu icon and other action icons on toolbar
        // don't use `setSupportActionBar(binding.toolbar)` here,
        // because navController would change toolbar title, we need to control it by ourselves
        setupToolbarMenu(binding.toolbar.menu)
        navController = binding.navHostFragment.getFragment<NavHostFragment>().navController
        navController.graph = SettingsRoute.createGraph(navController)
        binding.toolbar.setNavigationOnClickListener {
            // prevent navigate up when child fragment has enabled `OnBackPressedCallback`
            if (onBackPressedDispatcher.hasEnabledCallbacks()) {
                onBackPressedDispatcher.onBackPressed()
                return@setNavigationOnClickListener
            }
            // "minimize" the activity if we can't go back
            navController.navigateUp() || onSupportNavigateUp() || moveTaskToBack(false)
        }
        viewModel.toolbarTitle.observe(this) {
            binding.toolbar.title = it
        }
        viewModel.toolbarShadow.observe(this) {
            binding.toolbar.elevation = 0f
        }
        val systemBars = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        val lightStatus = systemBars.isAppearanceLightStatusBars
        val sections = TabletSections(binding.root, binding.navHostFragment, navController)
        binding.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sections.fit() }
        navController.addOnDestinationChangedListener { _, dest, _ ->
            sections.fit()
            val home = dest.hasRoute<SettingsRoute.Index>()
            val space = home && !HomeLayout.split(resources.configuration.screenWidthDp, resources.configuration.screenHeightDp) &&
                ThemeManager.UniverseThemes.any { it.name == ThemeManager.activeTheme.name }
            if (space) {
                // Match the sky above the planets. Insets still keep scrolling rows below the clock.
                binding.navHostFragment.setBackgroundColor(android.graphics.Color.BLACK)
            } else {
                applySettingsBackground(binding.navHostFragment)
            }
            systemBars.isAppearanceLightStatusBars = lightStatus && !space
            binding.toolbar.visibility = if (home) View.GONE else View.VISIBLE
            binding.navHostFragment.topPadding = if (home) binding.toolbar.paddingTop else 0
            binding.toolbar.navigationIcon = if (home) null else backArrow
            binding.toolbar.setTitleTextAppearance(this, if (home) R.style.SeeseaHomeTitle else R.style.ToolbarTitleText)
            dest.label?.let { viewModel.setToolbarTitle(it.toString()) }
            if (dest.hasRoute<SettingsRoute.Theme>()) {
                viewModel.disableToolbarShadow()
            } else {
                viewModel.enableToolbarShadow()
            }
        }
        if (savedInstanceState == null) processIntent(intent)
        checkNotificationPermission()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        processIntent(intent)
    }

    private fun processIntent(intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            Intent.ACTION_MAIN -> if (SetupActivity.shouldShowUp()) {
                startActivity<SetupActivity>()
            }
            Intent.ACTION_VIEW -> intent.data?.let {
                materialDialogBuilder(this)
                    .setTitle(R.string.pinyin_dict)
                    .setMessage(R.string.whether_import_dict)
                    .setNegativeButton(android.R.string.cancel) { _, _ -> }
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        navController.popBackStack(SettingsRoute.Index, false)
                        navController.navigateWithAnim(SettingsRoute.PinyinDict(it))
                    }
                    .show()
            }
            Intent.ACTION_RUN -> {
                val route = intent.parcelable<SettingsRoute>(EXTRA_SETTINGS_ROUTE) ?: return
                navController.popBackStack(SettingsRoute.Index, false)
                if (route != SettingsRoute.Index) navController.navigateWithAnim(route)
            }
        }
    }

    internal fun showUpdateProgress() {
        if (navController.currentDestination?.hasRoute<SettingsRoute.About>() != true) {
            navController.navigateWithAnim(SettingsRoute.About)
        }
    }

    private fun setupToolbarMenu(menu: Menu) {
        val iconTint = styledColor(android.R.attr.colorControlNormal)
        val density = resources.displayMetrics.density
        menu.item(R.string.save, R.drawable.ic_baseline_save_24, iconTint, true) {
            viewModel.toolbarSaveButtonOnClickListener.value?.invoke()
        }.apply {
            viewModel.toolbarSaveButtonOnClickListener
                .observe(this@MainActivity) { listener -> isVisible = listener != null }
        }
        val aboutMenuItems = listOf(
            menu.item(R.string.faq) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Const.faqUrl)))
            },
            menu.item(R.string.about) {
                navController.navigateWithAnim(SettingsRoute.About)
            }
        )
        viewModel.aboutButton.observe(this@MainActivity) { enabled ->
            aboutMenuItems.forEach { menu -> menu.isVisible = enabled }
        }
        // Sits to the left of the pencil and only exists while multi-select is active.
        val clearAllItem = menu.item(getString(R.string.i18n_fix2_clear_all), R.drawable.ic_baseline_delete_sweep_24, iconTint, true) {
            viewModel.toolbarClearAllButtonOnClickListener.value?.invoke()
        }
        viewModel.toolbarClearAllButtonOnClickListener.observe(this@MainActivity) { listener ->
            clearAllItem.isVisible = listener != null && viewModel.toolbarEditButtonVisible.value == true
        }
        viewModel.toolbarEditButtonVisible.observe(this@MainActivity) { visible ->
            clearAllItem.isVisible = visible && viewModel.toolbarClearAllButtonOnClickListener.value != null
        }
        menu.item(R.string.edit, R.drawable.ic_baseline_edit_24, iconTint, true) {
            viewModel.toolbarEditButtonOnClickListener.value?.invoke()
        }.apply {
            viewModel.toolbarEditButtonVisible.observe(this@MainActivity) { isVisible = it }
        }
        menu.item(R.string.delete, R.drawable.ic_baseline_delete_24, iconTint, true) {
            viewModel.toolbarDeleteButtonOnClickListener.value?.invoke()
        }.apply {
            viewModel.toolbarDeleteButtonOnClickListener
                .observe(this@MainActivity) { listener -> isVisible = listener != null }
        }
        // all menus should be invisible and enabled on demand
        menu.forEach { it.isVisible = false }
    }

    private var needNotifications by AppPrefs.getInstance().internal.needNotifications

    private fun checkNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                needNotifications = true
                return
            }
            // do not ask again if user denied the request
            if (!needNotifications) return
            // always show a dialog to explain why we need notification permission,
            // regardless of `shouldShowRequestPermissionRationale(...)`
            materialDialogBuilder(this)
                .setIconAttribute(android.R.attr.alertDialogIcon)
                .setTitle(R.string.notification_permission_title)
                .setMessage(R.string.notification_permission_message)
                .setNegativeButton(R.string.i_do_not_need_it) { _, _ ->
                    // do not ask again if user denied the request
                    needNotifications = false
                }
                .setPositiveButton(R.string.grant_permission) { _, _ ->
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
                }
                .show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 0) return
        // do not ask again if user denied the request
        needNotifications = grantResults.getOrNull(0) == PackageManager.PERMISSION_GRANTED
    }

    override fun onStop() {
        binding.root.removeCallbacks(applyAppearanceRunnable)
        if (appearanceReceiverRegistered) {
            unregisterReceiver(appearanceReceiver)
            appearanceReceiverRegistered = false
        }
        appearancePreferences.unregisterOnSharedPreferenceChangeListener(appearancePreferenceListener)
        ThemeManager.removeOnChangedListener(themeChangeListener)
        viewModel.saveIfConnected()
        super.onStop()
    }

    companion object {
        const val EXTRA_SETTINGS_ROUTE = "${BuildConfig.APPLICATION_ID}.EXTRA_SETTINGS_ROUTE"
    }

}
