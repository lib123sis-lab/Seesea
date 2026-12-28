/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings

import android.net.Uri
import android.os.Parcelable
import androidx.navigation.NavController
import androidx.navigation.NavType
import androidx.navigation.createGraph
import androidx.navigation.fragment.fragment
import androidx.savedstate.SavedState
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.data.localsend.LocalSendSettings
import org.fcitx.fcitx5.android.ui.main.AboutFragment
import org.fcitx.fcitx5.android.ui.main.MainFragment
import org.fcitx.fcitx5.android.ui.main.settings.addon.AddonConfigFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.BackupRestoreFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.KeySoundFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardSettingsFragment
import org.fcitx.fcitx5.android.ui.main.settings.global.GlobalConfigFragment
import org.fcitx.fcitx5.android.ui.main.settings.im.InputMethodConfigPageFragment
import org.fcitx.fcitx5.android.ui.main.settings.im.InputMethodListFragment
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeListFragment
import org.fcitx.fcitx5.android.utils.config.ConfigDescriptor
import org.fcitx.fcitx5.android.utils.parcelable
import kotlin.reflect.typeOf

@Parcelize
sealed class SettingsRoute : Parcelable {

    /* ========== Index ========== */

    @Serializable
    data object Index : SettingsRoute()

    @Serializable
    data object KeyboardOptions : SettingsRoute()
    @Serializable
    data object KeyCustomization : SettingsRoute()
    @Serializable
    data object KeySoundPicker : SettingsRoute()
    @Serializable
    data object FontLibrary : SettingsRoute()

    @Serializable
    data object Dictionary : SettingsRoute()
    @Serializable
    data object Components : SettingsRoute()

    @Serializable
    data object VoiceModels : SettingsRoute()
    @Serializable
    data object Suggestions : SettingsRoute()
    @Serializable
    data object FuzzySounds : SettingsRoute()
    @Serializable
    data object LanguageAndInput : SettingsRoute()

    /* ========== Fcitx ========== */

    @Serializable
    data object GlobalConfig : SettingsRoute()

    @Serializable
    data object InputMethodList : SettingsRoute()

    @Serializable
    data class InputMethodConfig(val name: String, val uniqueName: String) : SettingsRoute()

    @Serializable
    data class AddonConfig(val name: String, val uniqueName: String) : SettingsRoute()

    /* ========== Android ========== */

    @Serializable
    data object Theme : SettingsRoute()

    @Serializable
    data object Clipboard : SettingsRoute()

    @Serializable
    data object ClipboardSync : SettingsRoute()

    @Serializable
    data object ComponentLink : SettingsRoute()

    @Serializable
    data object BackupRestore : SettingsRoute()

    @Serializable
    data object Calculator : SettingsRoute()

    @Serializable
    data object EmojiSettings : SettingsRoute()


    @Serializable
    data object KeyboardLayout : SettingsRoute()

    @Serializable
    data object PinnedCorrections : SettingsRoute()

    @Serializable
    data object AppLicenses : SettingsRoute()

    @Serializable
    data object About : SettingsRoute()

    /* ========== External ========== */

    @Serializable
    data class ListConfig(val params: Params) : SettingsRoute() {
        @Parcelize
        @Serializable
        data class Params(val cfg: RawConfig, val desc: ConfigDescriptor<*, *>) : Parcelable {
            companion object {
                // https://developer.android.com/guide/navigation/design/kotlin-dsl#custom-types
                val NavType = object : NavType<Params>(isNullableAllowed = false) {
                    override fun put(bundle: SavedState, key: String, value: Params) {
                        bundle.putParcelable(key, value)
                    }

                    override fun get(bundle: SavedState, key: String): Params? {
                        return bundle.parcelable<Params>(key)
                    }

                    override fun serializeAsValue(value: Params): String {
                        // Serialized values must always be Uri encoded
                        return Uri.encode(Json.encodeToString(value))
                    }

                    override fun parseValue(value: String): Params {
                        // Navigation decodes the string before passing it to parseValue()
                        return Json.decodeFromString(value)
                    }
                }
            }
        }

        constructor(cfg: RawConfig, desc: ConfigDescriptor<*, *>) : this(Params(cfg, desc))

        val desc: ConfigDescriptor<*, *>
            get() = params.desc
        val cfg: RawConfig
            get() = params.cfg
    }

    @Serializable
    data class PinyinDict(val uri: String? = null) : SettingsRoute() {
        constructor(uri: Uri) : this(uri.toString())
    }

    @Serializable
    data class Punctuation(val title: String, val lang: String? = null) : SettingsRoute()

    @Serializable
    data object TableInputMethods : SettingsRoute()

    @Serializable
    data object PinyinCustomPhrase : SettingsRoute()

    @Serializable
    data object Translation : SettingsRoute()

    @Serializable
    data object PersonalDictionary : SettingsRoute()

    companion object {
        fun createGraph(controller: NavController) = controller.createGraph(Index) {
            val ctx = controller.context

            /* ========== Index ========== */

            fragment<MainFragment, Index> { label = "Seesea" }

            fragment<KeyboardSettingsFragment, KeyboardOptions> { label = ctx.getString(R.string.v2_keys) }
            fragment<org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyCustomizationFragment, KeyCustomization> {
                label = ctx.getString(R.string.key_custom_title)
            }
            fragment<KeySoundFragment, KeySoundPicker> { label = ctx.getString(R.string.key_sound_title) }
            fragment<PersonalDictionaryFragment, Dictionary> { label = ctx.getString(R.string.v2_dict) }
            fragment<ComponentManagementFragment, Components> { label = ctx.getString(R.string.settings_components) }
            fragment<VoiceModelsFragment, VoiceModels> { label = ctx.getString(R.string.v2_voice) }
            fragment<FuzzySoundsFragment, FuzzySounds> { label = ctx.getString(R.string.typo_sounds) }
            fragment<SuggestionsFragment, Suggestions> { label = ctx.getString(R.string.v2_candidates) }
            fragment<LanguageAndInputFragment, LanguageAndInput> { label = ctx.getString(R.string.v2_language) }

            /* ========== Fcitx ========== */

            fragment<GlobalConfigFragment, GlobalConfig>()
            fragment<InputMethodListFragment, InputMethodList> {
                label = ctx.getString(R.string.i18n_models_lang_installed)
            }
            fragment<InputMethodConfigPageFragment, InputMethodConfig>()
            fragment<AddonConfigFragment, AddonConfig>()

            /* ========== Android ========== */

            fragment<org.fcitx.fcitx5.android.ui.main.settings.theme.FontLibraryFragment, FontLibrary> { label = ctx.getString(R.string.library_font) }
            fragment<ThemeListFragment, Theme> {
                label = ctx.getString(R.string.v2_theme)
            }
            fragment<ComponentLinkFragment, ComponentLink> {
                label = ctx.getString(R.string.i18n_m2_toolbar_link)
            }
            fragment<LinkSyncFragment, ClipboardSync> {
                label = ctx.getString(R.string.settings_title_clipboard_sync)
            }
            fragment<ClipboardPageFragment, Clipboard> {
                label = ctx.getString(R.string.v2_clip)
            }
            fragment<PersonalDictionaryFragment, PinnedCorrections> { label = ctx.getString(R.string.v2_dict) }
            fragment<org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardLayoutFragment, KeyboardLayout> {
                label = ctx.getString(R.string.settings_keyboard_layout_title)
            }
            fragment<BackupRestoreFragment, BackupRestore> {
                label = ctx.getString(R.string.settings_home_row_backup)
            }
            fragment<CalculatorFragment, Calculator> { label = ctx.getString(R.string.settings_tool_calculator) }
            fragment<EmojiSettingsFragment, EmojiSettings> {
                label = ctx.getString(R.string.settings_emoji_title)
            }
            fragment<AppLicensesFragment, AppLicenses> {
                label = ctx.getString(R.string.i18n_license_title)
            }
            fragment<AboutFragment, About> {
                label = ctx.getString(R.string.about)
            }

            /* ========== External ========== */

            fragment<ListFragment, ListConfig>(
                typeMap = mapOf(typeOf<ListConfig.Params>() to ListConfig.Params.NavType)
            )
            fragment<PinyinDictionaryFragment, PinyinDict> {
                label = ctx.getString(R.string.pinyin_dict)
            }
            fragment<PunctuationEditorFragment, Punctuation>()
            fragment<TableInputMethodFragment, TableInputMethods> {
                label = ctx.getString(R.string.table_im)
            }
            fragment<PersonalDictionaryFragment, PinyinCustomPhrase> {
                label = ctx.getString(R.string.v2_dict)
            }
            fragment<TranslationSettingsFragment, Translation> { label = ctx.getString(R.string.hy_translate) }
            fragment<PersonalDictionaryFragment, PersonalDictionary> { label = ctx.getString(R.string.v2_dict) }
        }
    }
}
