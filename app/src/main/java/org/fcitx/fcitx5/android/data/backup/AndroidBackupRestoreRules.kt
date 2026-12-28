// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import org.fcitx.fcitx5.android.data.KeySound
import org.fcitx.fcitx5.android.data.prefs.LegacyInputModeRestore
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceUi
import org.fcitx.fcitx5.android.data.theme.ManagedThemePreference
import org.fcitx.fcitx5.android.data.theme.ThemeManager

/** Builds preflight rules from real registered settings. No edits or engine writes are performed. */
object AndroidBackupRestoreRules {
    /** Additional theme names must already come from validated, selected custom-theme files. */
    fun decode(bytes: ByteArray, validatedThemeNames: Set<String> = emptySet()): Map<String, Map<String, Any>> {
        require(validatedThemeNames.size <= 1000 && validatedThemeNames.all { it.length in 1..128 && it.none { c -> c.code < 32 || c == '/' || c == '\\' } }) { "主题清单不合法" }
        val providers = AndroidBackupPreferences.uiProviders()
        val themeNames = ThemeManager.getAllThemes().map { it.name }.toSet() + validatedThemeNames
        // Older archives can still carry settings for providers this build removed; keep the rest
        // of the import working by skipping those entries instead of rejecting the whole backup.
        return BackupPreferenceRules.decode(bytes, rules(AndroidBackupPreferences.portablePreferences(providers),
            providers.flatMap { it.managedPreferencesUi }, themeNames), skipUnknown = true)
    }

    private val bool = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.BOOLEAN)
    internal val inputTools = mapOf(
        LegacyInputModeRestore.LEGACY_MODE to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
            choices = setOf("PINYIN", "ENGLISH", "HANDWRITING")),
        LegacyInputModeRestore.LEGACY_NINE_KEY to bool,
    )
    // Export exactly the settings whose owning restore group supplies a validation rule.
    internal val existing = mapOf(
        BackupTypingControls.STORE to BackupTypingControls.rules,
        LegacyInputModeRestore.INPUT_TOOLS to inputTools.plus(
            "nine_key_pinned_candidates" to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
                predicate = { AndroidLearningDataRestore.validPinned(it as String) })),
        "nine-key-segmentation" to mapOf("locks" to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
            predicate = { AndroidLearningDataRestore.validLocks(it as String) }))
    ) + AndroidToolbarSettingsRestore.storeRules
    internal val extras = PortablePreferences.rules(existing)

    internal fun rules(registered: List<ManagedPreference<*>>, ui: List<ManagedPreferenceUi<*>>,
                       themeNames: Set<String> = emptySet()): Map<String, Map<String, BackupPreferenceRules.Rule>> {
        fun rule(kind: BackupPreferenceRules.Kind) = BackupPreferenceRules.Rule(kind)
        val defaults = linkedMapOf<String, BackupPreferenceRules.Rule>()
        for (preference in registered) {
            val expected = when (preference) {
                is ManagedPreference.PBool -> bool
                is ManagedPreference.PInt -> rule(BackupPreferenceRules.Kind.INTEGER)
                is ManagedPreference.PFloat -> rule(BackupPreferenceRules.Kind.FLOAT)
                is ManagedPreference.PString -> when (preference.key) {
                    KeySound.PREFERENCE -> BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING, choices = KeySound.validIds)
                    "appearance_family" -> BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
                        choices = themeNames + "", maxStringLength = 128)
                    else -> rule(BackupPreferenceRules.Kind.STRING)
                }
                is ManagedPreference.PStringLike<*> -> rule(BackupPreferenceRules.Kind.STRING)
                is ManagedThemePreference -> BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING, choices = themeNames, maxStringLength = 128)
                else -> throw IllegalArgumentException("未核实的偏好类型：${preference.key}")
            }
            require(defaults.put(preference.key, expected) == null) { "偏好键重复" }
        }
        val boundedNumericKeys = hashSetOf<String>()
        fun numeric(key: String, min: Int, max: Int, defaultValue: Int) {
            val current = requireNotNull(defaults[key]) { "数值界面没有对应偏好" }
            require(current.kind == BackupPreferenceRules.Kind.INTEGER && min <= max) { "数值界面元数据不合法" }
            // Automatic/default-label sentinels are intentionally supported by the existing widgets.
            defaults[key] = current.copy(predicate = { value -> (value as Int) in min..max || value == defaultValue })
            boundedNumericKeys.add(key)
        }
        for (item in ui) when (item) {
            is ManagedPreferenceUi.EditTextInt -> numeric(item.key, item.min, item.max, item.defaultValue)
            is ManagedPreferenceUi.SeekBarInt -> numeric(item.key, item.min, item.max, item.defaultValue)
            is ManagedPreferenceUi.TwinSeekBarInt -> {
                numeric(item.key, item.min, item.max, item.defaultValue)
                numeric(item.secondaryKey, item.min, item.max, item.secondaryDefaultValue)
            }
            is ManagedPreferenceUi.StringList<*> -> {
                val current = requireNotNull(defaults[item.key]) { "列表界面没有对应偏好" }
                require(current.kind == BackupPreferenceRules.Kind.STRING) { "列表界面类型不匹配" }
                @Suppress("UNCHECKED_CAST")
                val codec = item.codec as ManagedPreference.StringLikeCodec<Any>
                val choices = (item.entryValues.map { codec.encode(it) } + codec.encode(item.defaultValue)).toSet()
                defaults[item.key] = current.copy(choices = choices)
            }
        }
        require(defaults.filterValues { it.kind == BackupPreferenceRules.Kind.INTEGER || it.kind == BackupPreferenceRules.Kind.FLOAT }
            .keys.all { it in boundedNumericKeys }) { "数值偏好缺少已核实的范围，暂不支持恢复" }
        return extras + ("default" to defaults)
    }
}
