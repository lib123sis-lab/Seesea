// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.graphics.BitmapFactory
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.View
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.utils.config.ConfigType
import org.fcitx.fcitx5.android.utils.config.ConfigDescriptor
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.ListPreference
import org.fcitx.fcitx5.android.data.backup.AutoExportPrefs
import org.fcitx.fcitx5.android.data.backup.AndroidKeyboardSettingsRestore
import org.fcitx.fcitx5.android.data.backup.KeyboardSettingsRestore
import org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.NavDestination.Companion.hasRoute
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.junit.Assume.assumeTrue
import android.util.Log
import androidx.core.graphics.ColorUtils
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeLabels
import org.junit.Assert.*
import org.junit.Test

/**
 * Run only on disposable tablet AVDs. Changing themes also changes remembered
 * preset choices. Pass -e isolatedSettingsFixture true -e allSections true
 * to am instrument. To divide presets across devices, pass -e shards N and
 * -e shard i (zero based). Use -e deep true for child screens and dialogs.
 * -e nativePages true selects the four config routes with sample parameters.
 * Use -e only Saturn,Everest to limit presets for a focused rerun. Omit both for a complete run on a single device.
 */
class TabletThemeTest {
    @Test fun settingsForEveryPreset() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedSettingsFixture") == "true")
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.PRODUCT.contains("sdk_gphone"))
        assumeTrue(SettingsPalette.isTablet(app))
        val themes = ThemeManager.getAllThemes().filterNot { it is Theme.Custom }.toMutableList()
        val saved = ThemeManager.activeTheme
        val follow = ThemeManager.prefs.followSystemDayNightTheme
        val savedFollow = follow.getValue()
        val enabled = AutoExportPrefs.enabled(app)
        val deep = InstrumentationRegistry.getArguments().getString("deep") == "true"
        val nativePages = listOf(
            SettingsRoute.InputMethodConfig("Pinyin", "pinyin"),
            SettingsRoute.AddonConfig("Table", "table"),
            SettingsRoute.Punctuation("Punctuation"),
            SettingsRoute.ListConfig(RawConfig("Items", arrayOf(RawConfig("0", "Seesea"))),
                ConfigDescriptor.ConfigList("Items", ConfigType.TyList(ConfigType.TyString)))
        )
        val children = listOf(SettingsRoute.FontLibrary, SettingsRoute.Dictionary, SettingsRoute.Components,
            SettingsRoute.VoiceModels,
            SettingsRoute.FuzzySounds, SettingsRoute.GlobalConfig, SettingsRoute.InputMethodList,
            SettingsRoute.ComponentLink, SettingsRoute.Calculator, SettingsRoute.KeyboardLayout,
            SettingsRoute.PinnedCorrections, SettingsRoute.AppLicenses, SettingsRoute.TableInputMethods,
            SettingsRoute.PinyinCustomPhrase, SettingsRoute.PinyinDict())
        val fixtures = mutableListOf<Theme.Custom>()
        val destinations = listOf(SettingsRoute.LanguageAndInput, SettingsRoute.Suggestions,
            SettingsRoute.Theme, SettingsRoute.KeyboardOptions, SettingsRoute.EmojiSettings,
            SettingsRoute.Translation, SettingsRoute.Clipboard, SettingsRoute.BackupRestore, SettingsRoute.About,
            SettingsRoute.PersonalDictionary, SettingsRoute.ClipboardSync)
        try {
            instrumentation.runOnMainSync {
                follow.setValue(false)
                if (deep) AutoExportPrefs.setEnabled(app, true)
            }
            val args = InstrumentationRegistry.getArguments()
            if (deep && args.getString("only") == null) {
                val template = themes.filterIsInstance<Theme.Builtin>().first { it.name == "Everest" }
                val id = java.util.UUID.randomUUID().toString()
                fun sample(): String {
                    val path = java.io.File.createTempFile("preset-", ".jpg", app.cacheDir)
                    app.assets.open(requireNotNull(template.backgroundAsset)).use { input ->
                        path.outputStream().use { input.copyTo(it) }
                    }
                    return path.absolutePath
                }
                fixtures.add(template.deriveCustomNoBackground("Color-$id"))
                fixtures.add(template.deriveCustomBackground("Photo-$id", sample(), sample()))
                instrumentation.runOnMainSync { fixtures.forEach(ThemeManager::saveTheme) }
                themes.addAll(fixtures)
            }
            themes.forEachIndexed { index, theme ->
                val only = args.getString("only")?.split(",")
                if (only != null && theme.name !in only) return@forEachIndexed
                if (index % (args.getString("shards")?.toInt() ?: 1) != (args.getString("shard")?.toInt() ?: 0)) return@forEachIndexed
                instrumentation.runOnMainSync { ThemeManager.setNormalModeTheme(theme) }
                val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java)
                    .setAction(Intent.ACTION_RUN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
                fun checkUi(block: () -> Unit) {
                    val task = java.util.concurrent.FutureTask { block() }
                    instrumentation.runOnMainSync(task)
                    task.get()
                }
                try {
                    instrumentation.waitForIdleSync()
                    val routes = if (InstrumentationRegistry.getArguments().getString("allSections") == "true")
                        destinations else listOf(destinations[index % destinations.size])
                    checkUi {
                        assertEquals(theme.name, ThemeManager.activeTheme.name)
                        if (Build.VERSION.SDK_INT >= 31 && !ThemeManager.isCharacter(theme)) {
                            val palette = SettingsPalette.resolve(theme, theme.isDark, true)
                            assertEquals(theme.name, palette.accent, activity.getColor(R.color.settings_accent))
                        }
                        val mark = activity.findViewById<View>(R.id.home_wordmark)
                        assertTrue(theme.name, mark != null && mark.isShown && mark.width > 0)
                        if (theme.name == "Saturn") {
                            val photo = activity.findViewById<android.widget.ImageView>(R.id.home_photo)
                            assertTrue("Saturn cover", photo.isShown && photo.drawable != null)
                        }
                    }
                    val extra = if (deep && (theme is Theme.Custom || only != null || theme.name in setOf(
                        "南看海·浅色", "南看海·深色", "Saturn", "Everest", "MonetLight", "AMOLEDBlack",
                        "RoseDark", "Aquarius", "GroveLight", "Academy"))) children else emptyList()
                    val pages = if (args.getString("nativePages") == "true") nativePages else routes + extra
                    for (route in pages) {
                        checkUi {
                            val host = activity.supportFragmentManager.fragments.filterIsInstance<NavHostFragment>().first()
                            host.navController.navigate(route) { popUpTo(SettingsRoute.Index) { inclusive = false } }
                        }
                        instrumentation.waitForIdleSync()
                        SystemClock.sleep(if (route in nativePages) 850 else 70)
                        checkUi {
                            val host = activity.supportFragmentManager.fragments.filterIsInstance<NavHostFragment>().first()
                            assertTrue(host.navController.currentDestination?.hasRoute(route::class) == true)
                            val page = host.childFragmentManager.primaryNavigationFragment?.view
                            assertTrue(theme.name, page != null && page.isShown && page.width > 0 && page.height > 0)
                            if (route == SettingsRoute.Suggestions) {
                                val fragment = host.childFragmentManager.primaryNavigationFragment as PreferenceFragmentCompat
                                assertEquals(4, fragment.preferenceScreen.preferenceCount)
                                assertEquals(4, fragment.listView.adapter?.itemCount)
                            }
                            val surface = activity.getColor(R.color.settings_header)
                            for (text in listOf(R.color.settings_text, R.color.settings_secondary)) {
                                assertTrue(theme.name, ColorUtils.calculateContrast(activity.getColor(text), surface) >= 4.5)
                            }
                        }
                        if (deep) {
                            if (extra.isNotEmpty() && Build.VERSION.SDK_INT >= 29) {
                                val actions = when (route) {
                                    SettingsRoute.Theme -> listOf(R.id.candidate_bar_background)
                                    SettingsRoute.Translation -> listOf(R.id.hy_from, R.id.hy_to)
                                    SettingsRoute.EmojiSettings -> listOf(0)
                                    else -> emptyList()
                                }
                                for (id in actions) {
                                    checkUi {
                                        val host = activity.supportFragmentManager.fragments.filterIsInstance<NavHostFragment>().first()
                                        val page = host.childFragmentManager.primaryNavigationFragment!!
                                        if (id != 0) {
                                            val item = page.requireView().findViewById<View>(id)
                                            assertTrue("$route/$id", item != null && item.isShown && item.performClick())
                                        } else {
                                            (page as PreferenceFragmentCompat)
                                                .findPreference<androidx.preference.Preference>("default_emoji_skin_tone")!!
                                                .performClick()
                                        }
                                    }
                                    instrumentation.waitForIdleSync()
                                    SystemClock.sleep(160)
                                    checkUi {
                                        val sheet = android.view.inspector.WindowInspector.getGlobalWindowViews()
                                            .firstNotNullOfOrNull { it.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) }
                                        assertTrue("$route/$id", sheet != null && sheet.isShown &&
                                            sheet.width in 1..activity.window.decorView.width &&
                                            sheet.height in 1..activity.window.decorView.height)
                                    }
                                    instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                                    instrumentation.waitForIdleSync()
                                    SystemClock.sleep(120)
                                    checkUi {
                                        assertFalse("sheet still visible $route/$id", android.view.inspector.WindowInspector
                                            .getGlobalWindowViews().any { it.findViewById<View>(
                                                com.google.android.material.R.id.design_bottom_sheet)?.isShown == true })
                                    }
                                    Log.i("TabletThemeTest", "sheet ${theme.name} $route $id")
                                }
                            }
                            val keys = if (route == SettingsRoute.BackupRestore)
                                listOf("auto_export_period", "auto_export_retention") else emptyList()
                            for (key in keys) {
                                lateinit var page: PreferenceFragmentCompat
                                checkUi {
                                    val host = activity.supportFragmentManager.fragments.filterIsInstance<NavHostFragment>().first()
                                    page = host.childFragmentManager.primaryNavigationFragment as PreferenceFragmentCompat
                                    val pref = requireNotNull(page.findPreference<ListPreference>(key))
                                    assertTrue(key, pref.isVisible && pref.isEnabled)
                                    page.onDisplayPreferenceDialog(pref)
                                }
                                instrumentation.waitForIdleSync()
                                SystemClock.sleep(75)
                                checkUi {
                                    val popup = page.parentFragmentManager.findFragmentByTag(page.javaClass.name)
                                        as androidx.fragment.app.DialogFragment
                                    val dialog = popup.requireDialog() as androidx.appcompat.app.AlertDialog
                                    val decor = dialog.window!!.decorView
                                    assertTrue(key, dialog.isShowing && decor.width in 1..activity.window.decorView.width &&
                                        decor.height in 1..activity.window.decorView.height)
                                    assertTrue(key, dialog.listView.count >= 2 && dialog.listView.isShown)
                                    dialog.cancel()
                                }
                                instrumentation.waitForIdleSync()
                                checkUi { assertNull(page.parentFragmentManager.findFragmentByTag(page.javaClass.name)) }
                                Log.i("TabletThemeTest", "dialog ${theme.name} $key")
                            }
                        }
                        Log.i("TabletThemeTest", "rendered ${theme.name} ${route.javaClass.simpleName}")
                    }
                } finally {
                    instrumentation.runOnMainSync { activity.finish() }
                    instrumentation.waitForIdleSync()
                }
            }
        } finally {
            instrumentation.runOnMainSync {
                if (deep) AutoExportPrefs.setEnabled(app, enabled)
                follow.setValue(savedFollow)
                ThemeManager.setNormalModeTheme(saved)
                fixtures.forEach { ThemeManager.deleteTheme(it.name) }
            }
        }
    }

    @Test fun independentCorrectionsAfterLegacyRestore() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedSettingsFixture") == "true")
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.PRODUCT.contains("sdk_gphone"))
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ctx.getSharedPreferences("candidate_enhancements", 0)
        val keys = listOf("neighbor_correction", "typo_near", "typo_spelling", "typo_fuzzy_mode", "typo_pairs")
        val before = store.all
        try {
            store.edit().putBoolean(keys[0], false).putBoolean(keys[1], true).putBoolean(keys[2], true)
                .putInt(keys[3], 2).putInt(keys[4], 7).apply()
            assertEquals(CorrectionPolicy(false, false, 0, false), CorrectionPolicy.read(ctx))
            assertFalse(store.contains(keys[0]))
            assertEquals(7, store.getInt(keys[4], 0))
            store.edit().putBoolean(keys[1], true).apply()
            assertEquals(CorrectionPolicy(true, false, 0, false), CorrectionPolicy.read(ctx))
            fun restore(values: Map<String, Any>) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    AndroidKeyboardSettingsRestore.apply(ctx,
                        KeyboardSettingsRestore.Plan(emptyMap(), null, controls = values))
                }
            }
            restore(mapOf("neighbor" to false, keys[1] to true, keys[2] to true, keys[3] to 1))
            assertEquals(CorrectionPolicy(false, false, 0, false), CorrectionPolicy.read(ctx))
            restore(mapOf("neighbor" to true, keys[1] to false, keys[2] to false, keys[3] to 2, keys[4] to 7))
            assertEquals(CorrectionPolicy(false, false, 7, false), CorrectionPolicy.read(ctx))
        } finally {
            val edit = store.edit()
            for (key in keys) when (val value = before[key]) {
                is Boolean -> edit.putBoolean(key, value)
                is Int -> edit.putInt(key, value)
                else -> edit.remove(key)
            }
            edit.apply()
        }
    }

    @Test fun palettesAndImageBounds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val themes = ThemeManager.getAllThemes().filterNot { it is Theme.Custom }
        assertTrue(themes.size >= 50)
        themes.forEach { theme ->
            assertTrue(ThemeLabels.of(context, theme).isNotBlank())
            for (dark in listOf(false, true)) {
                val palette = SettingsPalette.resolve(theme, dark, true)
                assertTrue(theme.name, ColorUtils.calculateContrast(palette.accent, palette.surface) >= 4.5)
            }
            (theme as? Theme.Builtin)?.backgroundAsset?.let { asset ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.assets.open(asset).use { BitmapFactory.decodeStream(it, null, options) }
                assertTrue(asset, options.outWidth > 0 && options.outHeight > 0)
            }
        }
        Log.i("TabletThemeTest", "validated ${themes.size} palettes and bundled artwork")
    }
}
