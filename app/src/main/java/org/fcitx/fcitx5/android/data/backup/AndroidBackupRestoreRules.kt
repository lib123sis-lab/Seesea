// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import kotlinx.serialization.json.Json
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
        return BackupPreferenceRules.decode(bytes, rules(providers.flatMap { it.managedPreferences.values },
            providers.flatMap { it.managedPreferencesUi }, themeNames), skipUnknown = true)
    }

    internal fun rules(registered: List<ManagedPreference<*>>, ui: List<ManagedPreferenceUi<*>>,
                       themeNames: Set<String> = emptySet()): Map<String, Map<String, BackupPreferenceRules.Rule>> {
        fun rule(kind: BackupPreferenceRules.Kind) = BackupPreferenceRules.Rule(kind)
        val bool = rule(BackupPreferenceRules.Kind.BOOLEAN)
        val order = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING, predicate = { value ->
            val entries = Json.decodeFromString<List<String>>(value as String)
            entries.size <= 128 && entries.distinct().size == entries.size &&
                entries.all { it.length in 1..256 && it.none { c -> c.code < 32 || c.code == 127 } }
        })
        val hidden = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING_SET, maxStringLength = 256,
            predicate = { value -> (value as Set<*>).all { it is String && it.isNotEmpty() && it.none { c -> c.code < 32 || c.code == 127 } } })
        val pinnedCandidates = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING, maxStringLength = 65536,
            predicate = { value ->
                val raw = value as String
                raw.isEmpty() || run {
                    val lines = raw.lineSequence().filter { it.isNotEmpty() }.toList()
                    lines.size <= 120 && lines.all { line ->
                        val parts = line.split('\t')
                        parts.firstOrNull()?.isNotEmpty() == true && parts.size <= 9 &&
                            parts.drop(1).all { it.isNotEmpty() && it.none { c -> c.code < 32 || c.code == 127 } }
                    }
                }
            })
        val segmentationLocks = BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING, maxStringLength = 65536,
            predicate = { AndroidLearningDataRestore.validLocks(it as String) })
        val extras = mapOf(
            BackupTypingControls.STORE to BackupTypingControls.rules,
            "input-tools" to mapOf("mode" to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.STRING,
                choices = setOf("PINYIN", "ENGLISH", "HANDWRITING")),
                "nine-key" to bool,
                "handwriting-pause-ms" to BackupPreferenceRules.Rule(BackupPreferenceRules.Kind.LONG, integerRange = 700L..3000L),
                "nine_key_pinned_candidates" to pinnedCandidates),
            "nine-key-segmentation" to mapOf("locks" to segmentationLocks),
            "input-toolbar" to mapOf("order" to order, "grid-order" to order, "hidden" to hidden, "grid-hidden" to hidden, "autoAfterCommit" to bool).plus(ToolbarSettingsRestore.liftRules),
            LegacyToolbarVisibilitySchema.STORE to LegacyToolbarVisibilitySchema.KEYS.associateWith { bool },
            "key_customizations" to AndroidToolbarSettingsRestore.customRules,
            "handwriting-menu" to mapOf("order" to order, "hidden" to hidden)
        )
        check(extras.mapValues { it.value.keys } == AndroidBackupPreferences.extraKeys) { "导出与恢复偏好清单不一致" }
        val defaults = linkedMapOf<String, BackupPreferenceRules.Rule>()
        for (preference in registered) {
            val expected = when (preference) {
                is ManagedPreference.PBool -> bool
                is ManagedPreference.PInt -> rule(BackupPreferenceRules.Kind.INTEGER)
                is ManagedPreference.PFloat -> rule(BackupPreferenceRules.Kind.FLOAT)
                is ManagedPreference.PString, is ManagedPreference.PStringLike<*> -> rule(BackupPreferenceRules.Kind.STRING)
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
