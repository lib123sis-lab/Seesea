// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceRules.Kind
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceRules.Rule
import org.fcitx.fcitx5.android.data.localsend.DeviceNameRules
import org.fcitx.fcitx5.android.data.localsend.LocalSendService
import org.fcitx.fcitx5.android.data.localsend.LocalSendSettings
import org.fcitx.fcitx5.android.data.localsend.ReceivedDownloads
import org.fcitx.fcitx5.android.data.prefs.PowerSavePrefs
import org.fcitx.fcitx5.android.data.translation.HyHistory
import org.fcitx.fcitx5.android.data.translation.HyOptions
import org.fcitx.fcitx5.android.data.translation.HyPrompt
import org.fcitx.fcitx5.android.data.update.UpdateChecks
import org.fcitx.fcitx5.android.input.voice.VoiceQualityPreferences
import org.fcitx.fcitx5.android.ui.main.settings.AppLanguage

/** Only user choices cross devices. No translation text, peer identities, grants or job state. */
internal object AppPreferencePack : PreferencePack {
    private const val TRANSLATION = "hy-languages"
    private const val LANGUAGE = "app-language"
    private const val UPDATE = "release_checks"
    private const val NEARBY = "localsend"
    private const val VOICE = "voice-quality"
    private const val INHERIT = "editor.inherit"
    private val bool = Rule(Kind.BOOLEAN)
    private val language = Rule(Kind.INTEGER, predicate = { it as Int in HyPrompt.languages.indices })
    private val order = Rule(Kind.STRING, maxStringLength = 512, importString = { raw ->
        raw.split(',').filter { it in HyPrompt.languages }.distinct()
            .takeIf { it.size >= 2 }?.joinToString(",")
    }, predicate = {
        val tags = (it as String).split(',')
        tags.size >= 2 && tags.distinct().size == tags.size && tags.all { tag -> tag in HyPrompt.languages }
    })
    private val folder = Rule(Kind.STRING, maxStringLength = 255,
        predicate = { it == "" || RestoredFolder.valid(it as String) })
    val retentionOptions = listOf(7, 14, 30, 90)

    override val rules = mapOf(
        TRANSLATION to mapOf(
            "enabled" to Rule(Kind.STRING_SET, maxStringLength = 32, predicate = { value ->
                (value as Set<*>).count { it in HyPrompt.languages } >= 2
            }),
            "order" to order, "from" to language, "to" to language, "auto" to bool,
            "editor.order" to order, "editor.from" to language, "editor.to" to language,
            "editor.auto" to bool, INHERIT to bool, HyHistory.ENABLED to bool
        ),
        RestoredFolder.BACKUP.store to mapOf(
            "enabled" to bool, "period" to Rule(Kind.STRING, choices = AutoExportPrefs.Period.entries.map { it.name }.toSet()),
            "retention_days" to Rule(Kind.INTEGER, predicate = { it as Int in retentionOptions }),
            "auto_clean" to bool, "cleanup_interval_days" to Rule(Kind.INTEGER, integerRange = 1L..90L),
            "cleanup_scopes" to Rule(Kind.INTEGER, integerRange = 0L..AutoCleanup.ALL_SCOPES.toLong()),
            RestoredFolder.HINT to folder
        ),
        UPDATE to mapOf("enabled" to bool, "days" to Rule(Kind.INTEGER, predicate = { it as Int in UpdateChecks.periods })),
        VOICE to mapOf("auto-punctuation" to bool),
        NEARBY to mapOf(
            "nearby_allowed" to bool, "save_history" to bool,
            "alias" to Rule(Kind.STRING, maxStringLength = DeviceNameRules.MAX_NAME_CHARS, predicate = {
                it == "" || it is String && it.trim() == it && runCatching { DeviceNameRules.name(it) }.isSuccess
            })
        ),
        RestoredFolder.RECEIVE.store to mapOf(RestoredFolder.HINT to folder),
        LANGUAGE to mapOf(AppLanguage.KEY to Rule(Kind.STRING, choices = AppLanguage.tags.toSet())),
        PowerSavePrefs.PREFS to mapOf(PowerSavePrefs.KEY_DISABLE_ANIMATIONS to bool)
    )

    override fun export(context: Context): Map<String, Map<String, Any>> {
        val options = HyOptions(context)
        val active = options.active.map { HyPrompt.languages[it] }
        val pair = options.pair
        val editor = options.editorPair
        val translation = buildMap<String, Any> {
            put("enabled", active.toSet())
            put("order", active.joinToString(","))
            put("from", pair.first)
            put("to", pair.second)
            put("auto", options.auto())
            put("editor.order", options.editorLanguages.joinToString(",") { HyPrompt.languages[it] })
            // The editor follows the pill until the user chooses a direction there.
            if (editorKeys.none(options.prefs::contains)) put(INHERIT, true)
            else {
                put("editor.from", editor.first)
                put("editor.to", editor.second)
                put("editor.auto", options.editorAuto)
            }
            put(HyHistory.ENABLED, HyHistory.enabled(context))
        }
        return mapOf(
            TRANSLATION to translation,
            RestoredFolder.BACKUP.store to mapOf(
                "enabled" to AutoExportPrefs.enabled(context),
                "period" to AutoExportPrefs.period(context).name,
                "retention_days" to AutoExportPrefs.retentionDays(context),
                "auto_clean" to AutoExportPrefs.autoClean(context),
                "cleanup_interval_days" to AutoExportPrefs.cleanupIntervalDays(context),
                "cleanup_scopes" to AutoExportPrefs.cleanupScopes(context),
                RestoredFolder.HINT to RestoredFolder.BACKUP.capture(context)
            ),
            UPDATE to mapOf("enabled" to UpdateChecks.enabled(context), "days" to UpdateChecks.days(context)),
            VOICE to mapOf("auto-punctuation" to VoiceQualityPreferences.autoPunctuation(context)),
            NEARBY to mapOf("nearby_allowed" to LocalSendSettings.allowed(context),
                "save_history" to LocalSendSettings.savesHistory(context), "alias" to LocalSendSettings.alias(context)),
            RestoredFolder.RECEIVE.store to mapOf(RestoredFolder.HINT to RestoredFolder.RECEIVE.capture(context)),
            LANGUAGE to mapOf(AppLanguage.KEY to AppLanguage.current(context)),
            PowerSavePrefs.PREFS to mapOf(PowerSavePrefs.KEY_DISABLE_ANIMATIONS to PowerSavePrefs.disableAnimations(context))
        ).mapValues { (store, fields) ->
            fields.filter { (key, value) -> rules.getValue(store).getValue(key).accepts(value) }
        }.filterValues { it.isNotEmpty() }
    }

    private val editorKeys = setOf("editor.from", "editor.to", "editor.auto")

    override fun normalize(admitted: Map<String, Map<String, Any>>) = admitted.mapValues { (name, fields) ->
        if (name != TRANSLATION) return@mapValues fields
        val result = fields.toMutableMap()
        val enabled = (fields["enabled"] as? Set<*>)?.filterIsInstance<String>()
            ?.filterTo(linkedSetOf()) { it in HyPrompt.languages }
        if (enabled != null) {
            result["enabled"] = enabled
            fields["order"]?.let {
                result["order"] = HyPrompt.ordered(enabled, it as String).joinToString(",") { id -> HyPrompt.languages[id] }
            }
            for (key in listOf("from", "to")) {
                val id = fields[key] as? Int ?: continue
                if (HyPrompt.languages[id] !in enabled) result.remove(key)
            }
        }
        fields["editor.order"]?.let {
            result["editor.order"] = HyPrompt.editorOrder(it as String).joinToString(",") { id -> HyPrompt.languages[id] }
        }
        if (fields[INHERIT] != true || editorKeys.any { it in fields }) result.remove(INHERIT)
        result
    }

    override fun store(context: Context, name: String) = if (name == LANGUAGE)
        PreferenceManager.getDefaultSharedPreferences(context) else super.store(context, name)

    override fun writes(context: Context, values: Map<String, Map<String, Any>>) = project(values)

    internal fun project(values: Map<String, Map<String, Any>>): Map<String, Map<String, Any?>> =
        values.mapValues { (store, fields) ->
        when {
            store == TRANSLATION && fields[INHERIT] == true -> (fields - INHERIT) + editorKeys.associateWith { null }
            fields[RestoredFolder.HINT] == "" -> fields + (RestoredFolder.HINT to null)
            else -> fields
        }
    }

    override fun applied(context: Context, values: Map<String, Map<String, Any>>) {
        if (values[TRANSLATION]?.containsKey(HyHistory.ENABLED) == true) HyHistory.refresh(context)
        values[NEARBY]?.let { fields ->
            if (fields["nearby_allowed"] == false) LocalSendSettings.stop(context.applicationContext)
            else if ("alias" in fields && LocalSendSettings.isEnabled(context))
                LocalSendService.get(context).refreshNearby()
        }
        val schedule = values[RestoredFolder.BACKUP.store].orEmpty()
        if ("enabled" in schedule || "period" in schedule) AutoExportScheduler.sync(context)
        if (UPDATE in values) UpdateChecks.sync(context)
        (values[LANGUAGE]?.get(AppLanguage.KEY) as? String)?.let { AppLanguage.applyRestored(context, it) }
    }
}

/** Display-only hint for the folder picker. Never construct a URI, copy a grant or change the live destination. */
internal enum class RestoredFolder(val store: String) {
    BACKUP("auto-export"), RECEIVE("nearby-directory");

    private fun prefs(context: Context) = context.getSharedPreferences(store, Context.MODE_PRIVATE)

    fun capture(context: Context): String {
        val label = when (this) {
            BACKUP -> AutoExportPrefs.customDirectory(context)?.let { uri ->
                AutoExportTree.displayName(context, uri).takeUnless { it == uri.lastPathSegment || it == uri.toString() }
            }
            RECEIVE -> ReceivedDownloads.tree(context)?.let { ReceivedDownloads.label(context).substringAfterLast('/') }
        }
        return (label ?: prefs(context).getString(HINT, null))?.takeIf(::valid).orEmpty()
    }

    fun summary(context: Context, location: String): String {
        val previous = prefs(context).getString(HINT, null)?.takeIf(::valid) ?: return location
        return location + "\n" + context.getString(R.string.backup_folder_hint, previous)
    }

    fun clear(context: Context) = prefs(context).edit().remove(HINT).apply()

    companion object {
        const val HINT = "folder_hint"
        fun valid(name: String) = name.length in 1..255 && name == name.trim() && name !in setOf(".", "..") &&
            name.none { it in "/\\:" || it.isISOControl() || it.category == CharCategory.FORMAT }
    }
}
