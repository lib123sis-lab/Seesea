// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.content.Intent
import org.fcitx.fcitx5.android.data.theme.CandidateBarBackgroundStore
import org.fcitx.fcitx5.android.input.bar.CandidateBarBackgroundView
import android.os.Build
import android.os.SystemClock
import android.view.View
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.NavHostFragment
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.TwoStatePreference
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.core.view.descendants
import com.google.android.material.slider.Slider
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs
import org.fcitx.fcitx5.android.input.voice.VoiceQualityPreferences
import org.fcitx.fcitx5.android.ui.main.settings.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Only run on an explicitly selected disposable emulator. Never open history or start recording. */
class ManualSettingsInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private lateinit var activity: MainActivity

    private fun <T> main(block: () -> T): T {
        val task = java.util.concurrent.FutureTask<T> { block() }
        instrumentation.runOnMainSync(task)
        return task.get()
    }

    private fun await(label: String, ready: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 8000
        do {
            if (main(ready)) return
            SystemClock.sleep(60)
        } while (SystemClock.uptimeMillis() < end)
        fail("Timed out waiting for $label")
    }

    private fun host() = activity.supportFragmentManager.fragments.filterIsInstance<NavHostFragment>().single()
    private fun current() = host().childFragmentManager.primaryNavigationFragment
    private fun page(type: Class<out Fragment>) {
        await(type.simpleName) { current()?.let { type.isInstance(it) && it.isResumed && it.view?.isShown == true } == true }
        instrumentation.waitForIdleSync()
    }

    @Before fun start() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedSettingsFixture") == "true")
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.PRODUCT.contains("sdk_gphone"))
        activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java)
            .setAction(Intent.ACTION_RUN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        page(MainFragment::class.java)
    }

    @Test fun settingsOwnerAndLanguageOrder() {
        main {
            val ctx = requireNotNull(current()).requireContext()
            val factory = Class.forName("org.fcitx.fcitx5.android.ui.common.MaterialDialogsKt")
                .getMethod("materialDialogBuilder", android.content.Context::class.java)
            val dialog = (factory.invoke(null, ctx) as androidx.appcompat.app.AlertDialog.Builder).create()
            val mask = android.content.res.Configuration.UI_MODE_NIGHT_MASK
            assertTrue((dialog.context.resources.configuration.uiMode and mask) ==
                (ctx.resources.configuration.uiMode and mask))
            val order = org.fcitx.fcitx5.android.ui.main.settings.PillLanguageOrder(
                org.fcitx.fcitx5.android.data.translation.HyPrompt.languages, listOf(0, 1, 2, 3)
            )
            val list = order.view(ctx)
            assertTrue(list.adapter === order)
            assertTrue(order.move(0, 3))
            assertTrue(order.tags().toList() == listOf("en", "ja", "fr", "zh"))
            assertTrue(!order.move(0, 4))
            order.reset()
            assertTrue(order.tags().toList() == org.fcitx.fcitx5.android.data.translation.HyPrompt.defaults.toList())
        }
    }

    @After fun finish() {
        if (::activity.isInitialized) main { activity.finish() }
    }

    @Test fun backupOpensDirectlyFromHomeAndReturnsThere() {
        main {
            for (key in listOf("home_more", "home_voice", "advanced", "appearance", "battery_attribution", "key_custom")) {
                assertNull(screen().findPreference<androidx.preference.Preference>(key))
            }
        }
        main { assertNull(screen().findPreference<androidx.preference.Preference>("storage_attribution")) }
        click("backup_restore")
        page(org.fcitx.fcitx5.android.ui.main.settings.behavior.BackupRestoreFragment::class.java)
        main { assertTrue(host().navController.popBackStack()) }
        page(MainFragment::class.java)
        click("home_dictionary")
        page(org.fcitx.fcitx5.android.ui.main.settings.PersonalDictionaryFragment::class.java)
    }

    private fun screen() = current() as PreferenceFragmentCompat
    private fun boundRow(key: String): View {
        var row: View? = null
        await(key) {
            val list = screen().listView
            val adapter = list.adapter as? PreferenceGroupAdapter ?: return@await false
            val index = (0 until adapter.itemCount).firstOrNull { adapter.getItem(it)?.key == key } ?: return@await false
            row = list.findViewHolderForAdapterPosition(index)?.itemView
            if (row?.isShown != true) list.scrollToPosition(index)
            row?.isShown == true
        }
        return requireNotNull(row)
    }

    private fun click(key: String) {
        val row = boundRow(key)
        main { assertTrue(key, row.isEnabled && row.performClick()) }
    }

    private fun verify(key: String, expected: Boolean, read: () -> Boolean) {
        val row = boundRow(key)
        await("$key = $expected") {
            val pref = screen().findPreference<TwoStatePreference>(key)
            val widget = row.findViewById<android.widget.CompoundButton>(androidx.preference.R.id.switchWidget)
            pref != null && pref.isChecked == expected && pref.isEnabled &&
                widget != null && widget.isChecked == expected && widget.isEnabled && read() == expected
        }
    }

    @Test fun homeOpensFontsThroughThemeAndAppliesSelection() {
        val pref = org.fcitx.fcitx5.android.data.theme.ThemeManager.prefs.keyboardFontFamily
        val saved = pref.getValue()
        val scale = org.fcitx.fcitx5.android.data.theme.ThemeManager.prefs.keyboardFontPercent
        val originalScale = scale.getValue()
        try {
            click("home_theme")
            page(org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeListFragment::class.java)
            await("gallery font shortcut") { current()?.view?.findViewById<View>(R.id.library_open)?.performClick() == true }
            page(org.fcitx.fcitx5.android.ui.main.settings.theme.FontLibraryFragment::class.java)
            main {
                val slider = current()!!.requireView().findViewById<android.widget.SeekBar>(android.R.id.progress)
                assertEquals(originalScale - 85, slider.progress)
                slider.onKeyDown(android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
                    android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
                assertEquals((originalScale + 1).coerceAtMost(115), scale.getValue())
            }
            await("WenKai loaded") {
                val list = current()?.view?.findViewById<RecyclerView>(android.R.id.list)
                list?.findViewHolderForAdapterPosition(2)?.itemView?.performClick() == true
            }
            await("font applied") { pref.getValue() == org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily.WenKai }
            await("system font") {
                val list = current()?.view?.findViewById<RecyclerView>(android.R.id.list)
                list?.findViewHolderForAdapterPosition(1)?.itemView?.performClick() == true
            }
            await("font restored") { pref.getValue() == org.fcitx.fcitx5.android.data.theme.KeyboardFontFamily.Default }
        } finally {
            main { pref.setValue(saved); scale.setValue(originalScale) }
        }
    }

    @Test fun customCandidateImageBlursInPlaceAndResetKeepsWords() {
        assumeTrue(Build.VERSION.SDK_INT >= 31)
        val image = java.io.File(app.filesDir, "candidate-bar-background.png")
        assumeTrue(!CandidateBarBackgroundStore.hasImage(app) && image.createNewFile())
        val old = CandidateBarBackgroundStore.blurEnabled(app)
        try {
            val bitmap = android.graphics.Bitmap.createBitmap(120, 24, android.graphics.Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.CYAN)
            android.graphics.Canvas(bitmap).drawCircle(50f, 12f, 10f, android.graphics.Paint())
            image.outputStream().use { assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
            CandidateBarBackgroundStore.setBlurEnabled(app, false)
            click("home_theme")
            page(org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeListFragment::class.java)
            await("candidate background in themes") { current()?.view?.findViewById<View>(R.id.candidate_bar_background) != null }
            for (enabled in listOf(true, false, true)) {
                main { current()?.view?.findViewById<View>(R.id.candidate_bar_blur)?.performClick() }
                await("candidate blur preference=$enabled") { CandidateBarBackgroundStore.blurEnabled(app) == enabled }
            }
            main { assertTrue(host().navController.popBackStack()) }
            page(MainFragment::class.java)
            click("home_correction")
            page(SuggestionsFragment::class.java)
            fun layer(): CandidateBarBackgroundView? {
                val preview = screen().listView.findViewHolderForAdapterPosition(0)?.itemView as? android.view.ViewGroup
                return preview?.descendants?.filterIsInstance<CandidateBarBackgroundView>()?.singleOrNull()
            }
            await("candidate image") { layer()?.drawable != null }
            for (enabled in listOf(true, false, true)) {
                main { CandidateBarBackgroundStore.setBlurEnabled(app, enabled) }
                await("candidate blur=$enabled") { layer()?.blurred == enabled }
            }
            main { CandidateBarBackgroundStore.reset(app) }
            await("theme background") {
                val background = layer() ?: return@await false
                val row = (background.parent as android.view.ViewGroup).getChildAt(1) as android.view.ViewGroup
                background.drawable == null && !background.blurred && row.childCount >= 4
            }
        } finally {
            CandidateBarBackgroundStore.reset(app)
            CandidateBarBackgroundStore.setBlurEnabled(app, old)
        }
    }

    @Test fun soundSliderWritesAllFiveLevels() {
        val prefs = AppPrefs.getInstance().keyboard
        val original = prefs.soundOnKeyPress.getValue()
        val volume = prefs.soundOnKeyPressVolume.getValue()
        try {
            click("home_keyboard")
            page(org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardSettingsFragment::class.java)
            val row = boundRow("v2_audio")
            main {
                val slider = row.findViewById<Slider>(R.id.feedback_slider)
                assertEquals(4f, slider.valueTo, 0f)
                assertEquals(1f, slider.stepSize, 0f)
                fun move(code: Int) {
                    slider.onKeyDown(code, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
                    slider.onKeyUp(code, android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
                }
                slider.requestFocus()
                repeat(4) { move(android.view.KeyEvent.KEYCODE_DPAD_LEFT) }
                for (index in 0..4) {
                    if (index > 0) move(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
                    assertEquals(index.toFloat(), slider.value, 0f)
                    assertEquals(listOf("Disabled", "FollowingSystem", "Enabled", "Enabled", "Enabled")[index],
                        prefs.soundOnKeyPress.getValue().name)
                    assertEquals(listOf(0, 0, 20, 55, 100)[index], prefs.soundOnKeyPressVolume.getValue())
                }
            }
        } finally {
            main { prefs.soundOnKeyPressVolume.setValue(volume); prefs.soundOnKeyPress.setValue(original) }
        }
    }

    @Test fun numberRowAndTypoSwitchFollowRepeatedClicks() {
        val keyboard = AppPrefs.getInstance().keyboard
        val number = keyboard.showNumberRow
        val neighbor = org.fcitx.fcitx5.android.data.correction.NeighborCorrection
        val oldNumber = number.getValue()
        val oldNeighbor = neighbor.enabled(app)
        try {
            click("home_keyboard")
            page(org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardSettingsFragment::class.java)
            main {
                val screen = screen().preferenceScreen
                assertEquals(5, screen.preferenceCount)
                assertEquals(listOf(number.key, "key_custom", "v2_long_press", "v2_haptic", "v2_audio"),
                    (0..4).map { screen.getPreference(it).key })
            }
            repeat(4) { index ->
                click(number.key)
                val enabled = if (index % 2 == 0) !oldNumber else oldNumber
                verify(number.key, enabled) { number.getValue() }
                main { assertEquals(number.key, screen().preferenceScreen.getPreference(0).key) }
            }
            main { assertTrue(host().navController.popBackStack()) }
            page(MainFragment::class.java)
            click("home_correction")
            page(SuggestionsFragment::class.java)
            main {
                val contacts = screen().findPreference<androidx.preference.SwitchPreferenceCompat>("contacts_suggestion_enabled")
                assertEquals(screen().getString(org.fcitx.fcitx5.android.R.string.contacts_suggestion), contacts?.title)
                assertTrue(screen().findPreference<androidx.preference.Preference>("candidate_content") == null)
            }
            repeat(6) { index ->
                click("suggestions_neighbor")
                verify("suggestions_neighbor", if (index % 2 == 0) !oldNeighbor else oldNeighbor) {
                    neighbor.enabled(app)
                }
            }
        } finally {
            number.setValue(oldNumber)
            neighbor.setEnabled(app, oldNeighbor)
        }
    }

    @Test fun filteringAffectsActualCandidatesWithoutClearingForgottenWords() {
        val filter = org.fcitx.fcitx5.android.input.candidates.HiddenCandidates
        val before = filter.all()
        val key = "suggestions_filter_offensive"
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(app)
        val old = prefs.getBoolean(filter.FILTER_KEY, true)
        try {
            click("home_correction")
            page(SuggestionsFragment::class.java)
            repeat(2) {
                click(key)
                val expected = if (it == 0) !old else old
                verify(key, expected) { prefs.getBoolean(filter.FILTER_KEY, true) }
                assertEquals(expected || "傻逼" in before, filter.isHidden("傻逼"))
                assertEquals(before, filter.all())
            }
        } finally {
            prefs.edit().putBoolean(filter.FILTER_KEY, old).apply()
            filter.setFilterEnabled(old)
        }
    }

    @Test fun nextWordSwitchSurvivesLeavingAndReenteringCandidates() {
        val key = "suggestions_next_word"
        val prefs = app.getSharedPreferences("input-tools", android.content.Context.MODE_PRIVATE)
        val read = {
            val value = NineKeyPrefs.nextWordPrediction(app)
            assertEquals(value, prefs.getBoolean("nine_key_next_word_prediction", true))
            value
        }
        val before = read()
        try {
            click("home_correction")
            page(SuggestionsFragment::class.java)
            verify(key, before, read)
            click(key)
            verify(key, !before, read)
            main { assertTrue(host().navController.popBackStack()) }
            page(MainFragment::class.java)
            click("home_correction")
            page(SuggestionsFragment::class.java)
            verify(key, !before, read)
            click(key)
            verify(key, before, read)
        } finally {
            NineKeyPrefs.setNextWordPrediction(app, before)
        }
    }

    @Test fun languageEntryRendersTheCurrentKeyboardAndOpensTheAppLanguageChooser() {
        click("home_language")
        page(LanguageAndInputFragment::class.java)
        val title = main { activity.getString(R.string.language_page_app_language) }
        await("keyboard list") {
            val list = current()?.view as? RecyclerView ?: return@await false
            val adapter = list.adapter as? LanguagePageAdapter ?: return@await false
            val index = adapter.rows.indexOfFirst { it is LanguageRow.Action && it.title == title }
            if (index < 0 || adapter.rows.filterIsInstance<LanguageRow.Mode>().count { it.current } != 1) return@await false
            val view = list.findViewHolderForAdapterPosition(index)?.itemView
            if (view == null) list.scrollToPosition(index)
            (view as? android.view.ViewGroup)?.getChildAt(0)?.performClick() == true
        }
        instrumentation.waitForIdleSync()
        val deadline = SystemClock.uptimeMillis() + 4000
        do {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            if (root?.packageName?.toString() == app.packageName &&
                root.findAccessibilityNodeInfosByText(title).isNotEmpty() &&
                root.findAccessibilityNodeInfosByText(activity.getString(android.R.string.cancel)).isNotEmpty()) return
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < deadline)
        fail("Language chooser missing")
    }

    @Test fun clipboardControlsUseTheSevenRealBudgetsAndSuggestionPreference() {
        click("home_clipboard")
        page(ClipboardPageFragment::class.java)
        val row = boundRow(ClipboardPageFragment.RETENTION_KEY)
        main {
            val slider = row.findViewById<Slider>(R.id.manual_hours)
            assertArrayEquals(intArrayOf(1, 2, 3, 6, 12, 18, 24), ClipboardManager.RETENTION_HOUR_OPTIONS)
            assertEquals(6f, slider.valueTo, 0f)
            assertEquals(1f, slider.stepSize, 0f)
            assertEquals(ClipboardManager.retentionHours(), ClipboardManager.RETENTION_HOUR_OPTIONS[slider.value.toInt()])
        }
        main {
            val group = requireNotNull(screen().preferenceScreen)
            assertNull(group.findPreference<androidx.preference.Preference>("manual_save_images"))
            assertEquals("manual_suggestion", group.getPreference(1).key)
            assertEquals(activity.getString(R.string.manual_recent), group.getPreference(0).title.toString())
        }
        val suggestion = AppPrefs.getInstance().clipboard.clipboardSuggestion
        val old = suggestion.getValue()
        try {
            click("manual_suggestion")
            verify("manual_suggestion", !old) { suggestion.getValue() }
            click("manual_suggestion")
            verify("manual_suggestion", old) { suggestion.getValue() }
        } finally {
            suggestion.setValue(old)
        }
    }

    @Test fun voiceSwitchChangesTheFinalTextSettingWithoutRecording() {
        main { host().navController.navigate(org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute.VoiceModels) }
        page(VoiceModelsFragment::class.java)
        val original = VoiceQualityPreferences.autoPunctuation(app)
        val enabled = main { requireNotNull(screen().findPreference<TwoStatePreference>("voice_enabled")).isChecked }
        try {
            if (!enabled) click("voice_enabled")
            click("voice_auto_punctuation")
            verify("voice_auto_punctuation", !original) { VoiceQualityPreferences.autoPunctuation(app) }
            click("voice_auto_punctuation")
            verify("voice_auto_punctuation", original) { VoiceQualityPreferences.autoPunctuation(app) }
        } finally {
            VoiceQualityPreferences.setAutoPunctuation(app, original)
            if (!enabled) click("voice_enabled")
        }
    }

    @Test fun emojiButtonsUpdateTheRealPickerSizeAndPreview() {
        click("emoji")
        page(EmojiSettingsFragment::class.java)
        val size = AppPrefs.getInstance().symbols.emojiSize
        val old = size.getValue()
        try {
            await("emoji buttons") { current()?.view?.findViewById<View>(R.id.manual_large)?.isShown == true }
            main {
                val root = requireNotNull(current()?.view)
                if (Build.VERSION.SDK_INT >= 28) {
                    val group = requireNotNull(screen().preferenceScreen)
                    assertEquals(R.layout.manual_emoji, group.getPreference(0).layoutResource)
                    assertEquals("default_emoji_skin_tone", group.getPreference(1).key)
                }
                for ((id, expected) in listOf(R.id.manual_large to 30, R.id.manual_small to 18, R.id.manual_standard to 24)) {
                    root.findViewById<View>(id).performClick()
                    assertEquals(expected, size.getValue())
                    assertEquals(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                        expected.toFloat(), root.resources.displayMetrics),
                        root.findViewById<android.widget.TextView>(R.id.manual_glyphs).textSize, .5f)
                }
            }
        } finally {
            size.setValue(old)
        }
    }
}
