// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.content.Intent
import org.fcitx.fcitx5.android.data.theme.CandidateBarBackgroundStore
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.bar.CandidateBarBackgroundView
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.NavHostFragment
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.TwoStatePreference
import androidx.recyclerview.widget.RecyclerView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.core.view.descendants
import com.google.android.material.card.MaterialCardView
import com.google.android.material.slider.Slider
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.KeySound
import org.fcitx.fcitx5.android.data.KeySounds
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.voice.VoiceQualityPreferences
import org.fcitx.fcitx5.android.ui.main.settings.*
import org.fcitx.fcitx5.android.ui.main.settings.behavior.KeySoundFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardSettingsFragment
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Override one theme for a test, including restoration of the legacy fallback when unset. */
internal class ThemeGlassFixture(context: android.content.Context) : AutoCloseable {
    private val name = ThemeManager.activeTheme.name
    private val store = context.getSharedPreferences("keycap-style", android.content.Context.MODE_PRIVATE)
    private val key = "glass:$name"
    private val saved = store.all[key] as? Int
    private val ctx = context.applicationContext

    private fun write(value: Int?) {
        val editor = store.edit()
        if (value == null) editor.remove(key) else editor.putInt(key, value)
        editor.apply()
        ThemeManager.refreshAppearanceFont()
    }

    fun set(enabled: Boolean) {
        write(if (enabled) 1 else 0)
        assertEquals(enabled, KeycapStyle.read(ctx, name).glass)
    }

    override fun close() = write(saved)
}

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
            val saved = mutableListOf<List<String>>()
            val order = org.fcitx.fcitx5.android.ui.main.settings.PillLanguageOrder(
                org.fcitx.fcitx5.android.data.translation.HyPrompt.languages, listOf(0, 1, 2, 3),
                changed = { saved.add(it.toList()) }
            )
            val list = order.view(ctx)
            assertTrue(list.adapter === order)
            assertTrue(order.move(0, 3))
            assertTrue(order.tags().toList() == listOf("en", "ja", "fr", "zh"))
            assertTrue(saved.single() == order.tags().toList())
            assertTrue(!order.move(0, 4))
            val row = order.onCreateViewHolder(list, 0)
            fun toggle(position: Int): Boolean {
                order.onBindViewHolder(row, position)
                val check = requireNotNull(row.check)
                check.performClick()
                return check.isChecked
            }
            assertTrue(!toggle(3))
            assertTrue(saved.last() == listOf("en", "ja", "fr"))
            assertTrue(!toggle(2))
            assertTrue(saved.last() == listOf("en", "ja"))
            assertTrue(toggle(0)) // The last pair stays enabled and emits no change.
            assertTrue(saved.size == 3)
            assertTrue(toggle(2))
            assertTrue(saved.last() == listOf("en", "ja", "zh"))
            assertTrue(saved.size == 4)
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
                val slider = current()!!.requireView().findViewById<com.google.android.material.slider.Slider>(android.R.id.progress)
                assertEquals(originalScale, slider.value.toInt())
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

    @Test fun customCandidateImageStaysInThemesAndDoesNotAddASuggestionsPreview() {
        val image = java.io.File(app.filesDir, "candidate-bar-background.png")
        assumeTrue(!CandidateBarBackgroundStore.hasImage(app) && image.createNewFile())
        val glass = main { ThemeGlassFixture(app) }
        try {
            val bitmap = android.graphics.Bitmap.createBitmap(120, 24, android.graphics.Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.CYAN)
            android.graphics.Canvas(bitmap).drawCircle(50f, 12f, 10f, android.graphics.Paint())
            image.outputStream().use { assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
            main { glass.set(false) }
            click("home_theme")
            page(org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeListFragment::class.java)
            await("candidate background in themes") { current()?.view?.findViewById<View>(R.id.candidate_bar_background)?.isClickable == true }
            main { assertNull(current()?.view?.findViewById<View>(R.id.keyboard_glass_switch)) }
            main { assertTrue(host().navController.popBackStack()) }
            page(MainFragment::class.java)
            click("home_correction")
            page(SuggestionsFragment::class.java)
            for (enabled in listOf(true, false)) {
                main { glass.set(enabled) }
                instrumentation.waitForIdleSync()
                main {
                    val list = screen().listView
                    assertEquals(8, list.adapter?.itemCount)
                    assertTrue(list.descendants.none { it is CandidateBarBackgroundView })
                    assertTrue(CandidateBarBackgroundStore.hasImage(app))
                }
            }
        } finally {
            CandidateBarBackgroundStore.reset(app)
            main { glass.close() }
        }
    }

    @Test fun keySoundGridKeepsFeedbackLevelsAndUpdatesToneSummary() {
        val prefs = AppPrefs.getInstance().keyboard
        val tone = prefs.keySound
        val saved = tone.sharedPreferences.getString(tone.key, null)
        fun levels() = listOf(prefs.soundOnKeyPress.getValue(), prefs.soundOnKeyPressVolume.getValue(),
            prefs.hapticOnKeyPress.getValue(), prefs.buttonPressVibrationMilliseconds.getValue(),
            prefs.buttonPressVibrationAmplitude.getValue())
        val before = levels()
        try {
            click("home_keyboard")
            page(KeyboardSettingsFragment::class.java)
            click("key_sound_picker")
            page(KeySoundFragment::class.java)
            main {
                val root = requireNotNull(current()).requireView() as ViewGroup
                val cards = root.descendants.filterIsInstance<MaterialCardView>().toList()
                assertEquals(10, cards.size)
                assertEquals(activity.getString(R.string.tone_system), cards[0].contentDescription)
                assertEquals(activity.getString(R.string.tone_adelie), cards[1].contentDescription)
                assertEquals(KeySound.entries.map { it.displayName(activity) }, cards.map { it.contentDescription })
                assertEquals(1, cards.count { it.isChecked })
                val rows = cards.groupBy { it.parent }
                assertTrue(rows.size == 5 || rows.size == 2)
                for (row in rows.values) {
                    assertEquals(10 / rows.size, row.size)
                    for ((left, right) in row.sortedBy { it.left }.zipWithNext()) {
                        assertTrue(left.right <= right.left && left.top == right.top)
                        assertEquals(left.height, right.height)
                    }
                }
                for (card in cards) {
                    val label = card.descendants.filterIsInstance<TextView>().single()
                    assertNotNull(label.compoundDrawables[1])
                    assertTrue(label.top >= 0 && label.bottom <= card.height)
                    assertEquals(card.contentDescription, label.text)
                    assertFalse(card.isSoundEffectsEnabled)
                }
                for (toneIndex in cards.indices.toList() + listOf(1, 1)) {
                    val card = cards[toneIndex]
                    assertTrue(card.performClick())
                    assertSame(card, cards.single { it.isChecked && it.strokeWidth > 0 })
                    assertEquals(KeySound.entries[toneIndex], KeySounds.current())
                    assertEquals(before, levels())
                }
                assertTrue(host().navController.popBackStack())
            }
            page(KeyboardSettingsFragment::class.java)
            val row = boundRow("key_sound_picker")
            main {
                val title = row.findViewById<TextView>(android.R.id.title)
                val summary = row.findViewById<TextView>(android.R.id.summary)
                assertEquals(activity.getString(R.string.key_sound_title), title.text)
                assertEquals(activity.getString(R.string.tone_adelie), summary.text)
                assertTrue(title.right < summary.left && summary.right <= row.findViewById<View>(android.R.id.widget_frame).left)
            }
        } finally {
            main { tone.sharedPreferences.edit().putString(tone.key, saved).apply() }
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

    @Test fun numberRowAndIndependentCorrectionOptions() {
        val keyboard = AppPrefs.getInstance().keyboard
        val number = keyboard.showNumberRow
        val pinyin = keyboard.candidatePinyin
        val policy = org.fcitx.fcitx5.android.data.correction.CorrectionPolicy
        val oldNumber = number.getValue()
        val oldPinyin = pinyin.getValue()
        val before = policy.read(app)
        try {
            click("home_keyboard")
            page(org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardSettingsFragment::class.java)
            main {
                val screen = screen().preferenceScreen
                assertEquals(listOf(number.key, pinyin.key, "key_custom",
                    "key_sound_picker", "v2_haptic", "v2_audio"),
                    (0 until screen.preferenceCount).map { screen.getPreference(it).key })
                assertEquals(activity.getString(R.string.v2_candidate_pinyin), screen.getPreference(1).title)
            }
            repeat(4) { index ->
                click(number.key)
                val enabled = if (index % 2 == 0) !oldNumber else oldNumber
                verify(number.key, enabled) { number.getValue() }
                main { assertEquals(number.key, screen().preferenceScreen.getPreference(0).key) }
            }
            verify(pinyin.key, oldPinyin) { pinyin.getValue() }
            click(pinyin.key)
            verify(pinyin.key, !oldPinyin) { pinyin.getValue() }
            verify(number.key, oldNumber) { number.getValue() }
            main { assertTrue(host().navController.popBackStack()) }
            page(MainFragment::class.java)
            click("home_keyboard")
            page(org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardSettingsFragment::class.java)
            verify(pinyin.key, !oldPinyin) { pinyin.getValue() }
            click(pinyin.key)
            verify(pinyin.key, oldPinyin) { pinyin.getValue() }
            main { assertTrue(host().navController.popBackStack()) }
            page(MainFragment::class.java)
            click("home_correction")
            page(SuggestionsFragment::class.java)
            main {
                val contacts = screen().findPreference<androidx.preference.SwitchPreferenceCompat>("contacts_suggestion_enabled")
                assertEquals(screen().getString(org.fcitx.fcitx5.android.R.string.contacts_suggestion), contacts?.title)
                val rows = screen().preferenceScreen
                assertEquals(4, rows.preferenceCount)
                assertEquals(listOf("contacts_suggestion_enabled",
                    org.fcitx.fcitx5.android.input.InputToolPreferences.EMOJI_RECOMMEND, "suggestions_filter_offensive"),
                    (0..2).map { rows.getPreference(it).key })
                val group = rows.getPreference(3) as androidx.preference.PreferenceCategory
                assertEquals(screen().getString(org.fcitx.fcitx5.android.R.string.v2_typo), group.title)
                assertEquals(4, group.preferenceCount)
                assertEquals(listOf(policy.NEAR, policy.SPELL, policy.MODE),
                    (0..2).map { group.getPreference(it).key })
                assertTrue((0..2).all { group.getPreference(it).isEnabled })
                assertEquals(before, policy.read(app))
            }
            click(policy.MODE)
            page(org.fcitx.fcitx5.android.ui.main.settings.FuzzySoundsFragment::class.java)
        } finally {
            number.setValue(oldNumber)
            pinyin.setValue(oldPinyin)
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
            val choices = intArrayOf(1, 3, 12, 24, 72, 168, 720)
            assertArrayEquals(choices, ClipboardManager.RETENTION_HOUR_OPTIONS)
            assertEquals(choices.lastIndex.toFloat(), slider.valueTo, 0f)
            assertEquals(1f, slider.stepSize, 0f)
            assertEquals(ClipboardManager.retentionHours(), ClipboardManager.RETENTION_HOUR_OPTIONS[slider.value.toInt()])
            val ticks = row.findViewById<android.widget.LinearLayout>(R.id.manual_retention_ticks)
            assertEquals(choices.size, ticks.childCount)
            choices.forEachIndexed { index, hours ->
                val expected = if (hours <= 24) activity.getString(R.string.manual_hours, hours)
                    else activity.getString(R.string.manual_days, hours / 24)
                assertEquals(expected, (ticks.getChildAt(index) as android.widget.TextView).text.toString())
                slider.value = index.toFloat()
                assertEquals(expected, row.findViewById<android.widget.TextView>(R.id.manual_hours_value).text.toString())
            }
            slider.value = choices.indexOf(ClipboardManager.retentionHours()).toFloat()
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
