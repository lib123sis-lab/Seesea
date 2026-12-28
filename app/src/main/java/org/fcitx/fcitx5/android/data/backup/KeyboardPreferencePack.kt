// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.RecentlyUsed
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceRules.Kind
import org.fcitx.fcitx5.android.data.backup.BackupPreferenceRules.Rule
import org.fcitx.fcitx5.android.data.correction.SpellSuggest
import org.fcitx.fcitx5.android.data.keyboard.KeyboardMode
import org.fcitx.fcitx5.android.data.keyboard.KeyboardModeStore as Modes
import org.fcitx.fcitx5.android.data.prefs.LegacyInputModeRestore
import org.fcitx.fcitx5.android.data.prefs.NineKeyPrefs
import org.fcitx.fcitx5.android.input.InputToolPreferences as Tools
import org.fcitx.fcitx5.android.input.adaptive.CompactKeyboard as Compact
import org.fcitx.fcitx5.android.input.adaptive.FloatingLayoutProfiles as Profiles
import org.fcitx.fcitx5.android.input.adaptive.OneHandLayout
import org.fcitx.fcitx5.android.input.candidates.EnglishHabit
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragPolicy
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightDragPreferences
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightPolicy
import org.fcitx.fcitx5.android.input.keyboard.NineKeySideColumn as Column
import org.fcitx.fcitx5.android.input.picker.PickerData
import org.fcitx.fcitx5.android.input.picker.PickerWindow

/** Layout settings use several stores, including one that must work before the device is unlocked. */
internal object KeyboardPreferencePack : PreferencePack {
    private const val APP_RULES = "app-rules"
    private const val PICKER = RecentlyUsed.PREFERENCE_NAME
    private val emojiPins = PickerWindow.Key.Emoji.name + ".pinned"
    private val emojiSeeded = PickerWindow.Key.Emoji.name + ".seeded"
    private val emoticonPins = PickerWindow.Key.Emoticon.name + ".pinned"
    private val pickerItems by lazy {
        mapOf(
            emojiPins to buildSet {
                addAll(PickerData.PinnedRecentEmoji)
                PickerData.Emoji.forEach { (_, items) -> addAll(items) }
            },
            emoticonPins to buildSet { PickerData.Emoticon.forEach { (_, items) -> addAll(items) } }
        )
    }

    // Recent history is local. Only emoji seeds on first open, so its list and seed flag travel together.
    private fun pickerValues(values: Map<String, *>): Map<String, Any> = buildMap {
        for (key in listOf(emojiPins, emoticonPins)) {
            val raw = values[key] as? String ?: continue
            if (raw.length > 65536 || key == emojiPins && values[emojiSeeded] != true) continue
            val entries = try { Json.decodeFromString<List<String>>(raw) } catch (_: Exception) { continue }
            val accepted = entries.filter { it in pickerItems.getValue(key) }.distinct()
            // An explicit [] clears pins. A list made entirely of retired entries must not.
            if (entries.isNotEmpty() && accepted.isEmpty()) continue
            put(key, Json.encodeToString<List<String>>(accepted))
            if (key == emojiPins) put(emojiSeeded, true)
        }
    }

    private val bool = Rule(Kind.BOOLEAN)
    private fun choices(ids: List<String>) = Rule(Kind.STRING, choices = ids.toSet())
    private val flags = mapOf(
        Tools.Tool.HANDWRITING.key to true, Tools.Tool.VOICE_CN.key to true,
        Tools.HANDWRITING_ON_KEYBOARD to false,
        EnglishHabit.PREF_KEY to true,
        SpellSuggest.PREF_ENABLED to SpellSuggest.DEFAULT_ENABLED,
        SpellSuggest.PREF_AUTOCORRECT to SpellSuggest.DEFAULT_AUTOCORRECT,
        NineKeyPrefs.KEY_SENTENCE_CANDIDATES to true, NineKeyPrefs.KEY_DEFER_PREWARM to false,
        NineKeyPrefs.KEY_DIRECT_DIGITS to false, NineKeyPrefs.KEY_FUZZY to true,
        NineKeyPrefs.KEY_SHARDED_ALL to true, NineKeyPrefs.KEY_SPLIT_ALTERNATIVES to true,
        NineKeyPrefs.KEY_DP_SENTENCES to true
    )
    private val scopes = Profiles.Mode.entries.flatMap { mode ->
        Profiles.Orientation.entries.map { Profiles.Scope(mode, it) }
    }
    private val hands = Profiles.Orientation.entries.map(Profiles::handPrefix)
    private val profileKeys = scopes.associateWith { Profiles.updates(it, Profiles.Snapshot()).keys }
    private val layoutRules = buildMap {
        val side = Rule(Kind.FLOAT, floatRange = OneHandLayout.MIN..1f)
        for (prefix in hands) {
            put(prefix + "width", side)
            put(prefix + "height", side)
        }
        val fraction = Rule(Kind.FLOAT, floatRange = 0f..1f)
        // Physical rendering clamps dp to the current viewport, including when the host is split.
        val dimension = Rule(Kind.INTEGER, integerRange = 0L..16384L)
        for (scope in scopes) {
            val prefix = Profiles.prefix(scope)
            put(prefix + "present", bool)
            put(prefix + "position-x", fraction)
            put(prefix + "position-y", fraction)
            put(prefix + "width-dp", dimension)
            put(prefix + "keys-height-dp", dimension)
        }
    }
    override val rules = mapOf(
        PICKER to mapOf(emojiPins to Rule(Kind.STRING), emojiSeeded to bool, emoticonPins to Rule(Kind.STRING)),
        Modes.PREFS to mapOf(
            Modes.KEY_ORDER to Rule(Kind.STRING), Modes.KEY_ENABLED to Rule(Kind.STRING),
            Modes.KEY_CURRENT to choices(KeyboardMode.compatible.map { it.id })
        ),
        Compact.PREFS to mapOf(
            "mode" to choices(Compact.Mode.entries.map { it.name }),
            "side" to choices(Compact.Side.entries.map { it.name }),
            "auto-window" to bool, "lock-size" to bool,
            APP_RULES to Rule(Kind.STRING_SET)
        ),
        Profiles.PREFS to layoutRules,
        Modes.IME_PREFS to flags.keys.associateWith { bool } + mapOf(
            Tools.KEYBOARD_HEIGHT_SCALE to Rule(Kind.FLOAT, predicate = { it as Float in KeyboardHeightPolicy.SCALES }),
            KeyboardHeightDragPreferences.KEY to Rule(Kind.FLOAT,
                floatRange = KeyboardHeightDragPolicy.MIN_RATIO..KeyboardHeightDragPolicy.MAX_RATIO),
            NineKeyPrefs.KEY_SIDE_COLUMN_MODE to choices(NineKeyPrefs.SideColumnMode.entries.map { it.value })
        ),
        Column.PREFS to mapOf(Column.KEY_WIDTH_DP to Rule(Kind.INTEGER,
            predicate = { it == 0 || (it as Int) in Column.MIN_WIDTH_DP..Column.MAX_WIDTH_DP }))
    )

    override fun store(context: Context, name: String): SharedPreferences = when (name) {
        Compact.PREFS -> Compact.preferences(context)
        PICKER -> super.store(FcitxApplication.getInstance().directBootAwareContext, name)
        else -> super.store(context, name)
    }

    override fun export(context: Context) = capture(
        rules.keys.associateWith { store(context, it).all },
        context.resources.configuration.smallestScreenWidthDp >= 600
    )

    internal fun capture(stores: Map<String, Map<String, *>>, tablet: Boolean): Map<String, Map<String, Any>> {
        fun read(name: String, defaults: Map<String, Any>) = defaults.mapValues { (key, fallback) ->
            stores[name]?.get(key)?.takeIf { rules.getValue(name).getValue(key).accepts(it) } ?: fallback
        }
        val legacy = stores[Modes.IME_PREFS].orEmpty()
        val selected = runCatching { LegacyInputModeRestore.plan(mapOf(
            Modes.IME_MODE to (legacy[Modes.IME_MODE] as? String ?: "PINYIN"),
            Modes.IME_NINE_KEY to (legacy[Modes.IME_NINE_KEY] == true)
        ))?.modeId }.getOrNull() ?: KeyboardMode.Pinyin26.id
        val modes = read(Modes.PREFS, mapOf(
            Modes.KEY_ORDER to "", Modes.KEY_ENABLED to "", Modes.KEY_CURRENT to selected
        ))
        val compact = stores[Compact.PREFS].orEmpty()
        val apps = (compact["apps"] as? Set<*>).orEmpty().filterIsInstance<String>()
            .mapTo(linkedSetOf()) { "$it=${compact["app:$it"]}" }
        val layouts = stores[Profiles.PREFS].orEmpty()
        val geometry = buildMap {
            for (scope in scopes) putAll(Profiles.updates(scope, Profiles.load(layouts, scope)))
            for (prefix in hands) {
                val hand = OneHandLayout.of(layouts[prefix + "width"] as? Float ?: OneHandLayout.DEFAULT,
                    layouts[prefix + "height"] as? Float ?: OneHandLayout.DEFAULT)
                put(prefix + "width", hand.width)
                put(prefix + "height", hand.height)
            }
        }
        return mapOf(
            PICKER to pickerValues(stores[PICKER].orEmpty()),
            Modes.PREFS to modeValues(modes, useDefaults = true),
            Compact.PREFS to read(Compact.PREFS, mapOf(
                "mode" to Compact.Mode.FULL.name, "side" to Compact.Side.CENTER.name,
                "auto-window" to tablet, "lock-size" to false
            )) + (APP_RULES to validApps(apps)),
            Profiles.PREFS to geometry.filter { (key, value) -> layoutRules.getValue(key).accepts(value) },
            Modes.IME_PREFS to read(Modes.IME_PREFS, flags + mapOf(
                Tools.KEYBOARD_HEIGHT_SCALE to Tools.DEFAULT_KEYBOARD_HEIGHT_SCALE,
                KeyboardHeightDragPreferences.KEY to KeyboardHeightDragPolicy.DEFAULT_RATIO,
                NineKeyPrefs.KEY_SIDE_COLUMN_MODE to NineKeyPrefs.SideColumnMode.AUTO.value
            )),
            Column.PREFS to read(Column.PREFS, mapOf(Column.KEY_WIDTH_DP to 0))
        ).filterValues { it.isNotEmpty() }
    }

    private fun modeValues(raw: Map<String, Any>, useDefaults: Boolean): Map<String, Any> {
        fun ids(key: String) = Modes.compatibleIds((raw[key] as? String).orEmpty().split(',').map(String::trim))
        val requested = ids(Modes.KEY_ENABLED)
        if (!useDefaults && requested.isEmpty()) return emptyMap()
        val order = Modes.normalizeOrder(ids(Modes.KEY_ORDER) + requested)
        val enabled = Modes.normalizeEnabled(requested, order)
        val current = (raw[Modes.KEY_CURRENT] as? String)?.takeIf { it in enabled } ?: enabled.first()
        return mapOf(Modes.KEY_ORDER to order.joinToString(","), Modes.KEY_ENABLED to enabled.joinToString(","),
            Modes.KEY_CURRENT to current)
    }

    private val packageName = Regex("[a-zA-Z][a-zA-Z0-9_]*(?:[.][a-zA-Z][a-zA-Z0-9_]*)*")
    private fun validPackage(name: String) = name.length in 1..255 && name.matches(packageName)
    private val appPolicies = Compact.Rule.entries.filterNot { it == Compact.Rule.DEFAULT }.map { it.name }
    private fun validApps(rows: Set<*>): Set<String> = rows.filterIsInstance<String>().filter { row ->
        validPackage(row.substringBefore('=')) && row.substringAfter('=', "") in appPolicies
    }.groupBy { it.substringBefore('=') }.values.mapNotNullTo(linkedSetOf()) { it.singleOrNull() }

    override fun normalize(admitted: Map<String, Map<String, Any>>) = admitted.mapValues { (name, values) ->
        when (name) {
            PICKER -> pickerValues(values)
            Modes.PREFS -> modeValues(values, useDefaults = false)
            Compact.PREFS -> {
                val rows = values[APP_RULES] as? Set<*> ?: return@mapValues values
                val valid = validApps(rows)
                if (valid.isEmpty() && rows.isNotEmpty()) values - APP_RULES else values + (APP_RULES to valid)
            }
            Profiles.PREFS -> buildMap {
                // Ignore incomplete drags rather than combining two devices' coordinates.
                for ((scope, keys) in profileKeys) {
                    if (values[Profiles.prefix(scope) + "present"] == true && values.keys.containsAll(keys))
                        keys.forEach { put(it, values.getValue(it)) }
                }
                for (prefix in hands) {
                    val width = values[prefix + "width"] ?: continue
                    val height = values[prefix + "height"] ?: continue
                    put(prefix + "width", width)
                    put(prefix + "height", height)
                }
            }
            else -> values
        }
    }.filterValues { it.isNotEmpty() }

    override fun writes(context: Context, values: Map<String, Map<String, Any>>) = updates(values,
        if (values[Compact.PREFS]?.containsKey(APP_RULES) == true) store(context, Compact.PREFS).all else emptyMap<String, Any>())

    // The legacy IME reads these two keys even for modern layouts. Compute them
    // from the same stable ID on export and restore, including on first launch.
    internal fun projection(values: Map<String, Map<String, Any>>): Map<String, Any> {
        val id = values[Modes.PREFS]?.get(Modes.KEY_CURRENT) as? String ?: return emptyMap()
        val current = requireNotNull(KeyboardMode.of(id))
        return mapOf(Modes.IME_MODE to current.imeModeName, Modes.IME_NINE_KEY to (current == KeyboardMode.Pinyin9))
    }

    internal fun updates(values: Map<String, Map<String, Any>>, localCompact: Map<String, *>): Map<String, Map<String, Any?>> {
        val writes = values.toMutableMap<String, Map<String, Any?>>()
        values[Modes.PREFS]?.let { modes ->
            writes[Modes.PREFS] = modes + (Modes.KEY_LEGACY_MAPPED to true)
            writes[Modes.IME_PREFS] = values[Modes.IME_PREFS].orEmpty() + projection(values)
        }
        val compact = values[Compact.PREFS] ?: return writes
        val rows = compact[APP_RULES] as? Set<*> ?: return writes
        val entries = validApps(rows).associate { it.substringBefore('=') to it.substringAfter('=') }
        writes[Compact.PREFS] = buildMap {
            putAll(compact - APP_RULES)
            put("apps", entries.keys.toSet())
            for (key in localCompact.keys) if (key.startsWith("app:") && validPackage(key.substring(4)))
                put(key, null)
            for ((name, rule) in entries) put("app:$name", rule)
        }
        return writes
    }

    override fun applied(context: Context, values: Map<String, Map<String, Any>>) {
        if (Modes.IME_PREFS in values) NineKeyPrefs.invalidateAfterRestore()
        Compact.restored()
    }
}
