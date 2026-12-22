/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.im

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.slider.Slider
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.Key
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.candidates.EnglishHabit
import org.fcitx.fcitx5.android.ui.common.glassDialogBuilder
import org.fcitx.fcitx5.android.ui.common.withLoadingDialog
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.settings.KeyPreferenceUi
import org.fcitx.fcitx5.android.ui.main.settings.LanguagePageAdapter
import org.fcitx.fcitx5.android.ui.main.settings.LanguageRow
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.applyNavBarInsetsBottomPadding
import org.fcitx.fcitx5.android.utils.config.ConfigDescriptor
import org.fcitx.fcitx5.android.utils.config.ConfigDescriptor.ConfigBool
import org.fcitx.fcitx5.android.utils.config.ConfigDescriptor.ConfigCustom
import org.fcitx.fcitx5.android.utils.config.ConfigDescriptor.ConfigEnum
import org.fcitx.fcitx5.android.utils.config.ConfigDescriptor.ConfigEnumList
import org.fcitx.fcitx5.android.utils.config.ConfigDescriptor.ConfigExternal
import org.fcitx.fcitx5.android.utils.config.ConfigDescriptor.ConfigInt
import org.fcitx.fcitx5.android.utils.config.ConfigDescriptor.ConfigKey
import org.fcitx.fcitx5.android.utils.config.ConfigDescriptor.ConfigList
import org.fcitx.fcitx5.android.utils.config.ConfigDescriptor.ConfigString
import org.fcitx.fcitx5.android.utils.config.ConfigType
import org.fcitx.fcitx5.android.utils.lazyRoute
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import org.fcitx.fcitx5.android.utils.parcelableArray
import org.fcitx.fcitx5.android.utils.toast
import timber.log.Timber
import kotlin.math.roundToInt

/**
 * Input method option page on the grouped card list.
 *
 * The rows are generated from the fcitx IM config descriptor instead of AndroidX preferences:
 * booleans become inline switches, enums single-choice rows, numbers and strings dialogs, and
 * the remaining external entries keep their existing dedicated screens. Every change is written
 * straight back through [FcitxAPI.setImConfig], so there is no "save on back" state to lose.
 */
class InputMethodConfigPageFragment : Fragment() {

    private val args by lazyRoute<SettingsRoute.InputMethodConfig>()
    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var list: RecyclerView
    private lateinit var adapter: LanguagePageAdapter

    private var raw: RawConfig? = null
    private var configLoaded = false

    /** Rows are rebuilt on every write, so ids only need to survive one build. */
    private var rowSeq = 0
    private val toggleWriters = mutableMapOf<String, (Boolean) -> Unit>()
    private val choiceHandlers = mutableMapOf<String, () -> Unit>()

    private val isRime: Boolean
        get() = args.uniqueName == "rime"

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        list = RecyclerView(requireContext()).apply {
            layoutManager = LinearLayoutManager(requireContext())
            itemAnimator = null
            clipToPadding = false
            setPadding(dp(16), 0, dp(16), dp(24))
            applyNavBarInsetsBottomPadding()
        }
        adapter = LanguagePageAdapter(
            onAction = ::onAction,
            onToggle = { id, checked -> toggleWriters[id]?.invoke(checked) },
            onChoice = { id -> choiceHandlers[id]?.invoke() }
        )
        list.adapter = adapter
        return list
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel.setToolbarTitle(args.name)
        viewModel.disableAboutButton()
        viewLifecycleOwner.lifecycleScope.withLoadingDialog(requireContext()) {
            load()
        }
    }

    private suspend fun load() {
        val config = try {
            viewModel.fcitx.runOnReady { getImConfig(args.uniqueName) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Unable to load IM config for ${args.uniqueName}")
            null
        }
        currentCoroutineContext().ensureActive()
        raw = config
        configLoaded = config?.findByName("cfg") != null && config.findByName("desc") != null
        rebuild()
    }

    private fun rebuild() {
        val ctx = requireContext()
        toggleWriters.clear()
        choiceHandlers.clear()
        rowSeq = 0
        val rows = mutableListOf<LanguageRow>()

        val config = raw
        if (config == null || !configLoaded) {
            rows += LanguageRow.Note(ctx.getString(R.string.config_addon_not_loaded))
        } else {
            val cfg = config.findByName("cfg")
            val desc = config.findByName("desc")
            val topLevel: ConfigDescriptor.ConfigTopLevelDef? = try {
                ConfigDescriptor.parseTopLevel(desc!!).fold({ null }, { it })
            } catch (e: Exception) {
                Timber.w(e, "Unable to parse IM config descriptor for ${args.uniqueName}")
                null
            }
            if (topLevel == null) {
                rows += LanguageRow.Note(ctx.getString(R.string.config_addon_not_loaded))
            } else {
                val hideKeys = AppPrefs.getInstance().advanced.hideKeyConfig.getValue()
                topLevel.values.forEach { addRows(rows, cfg, it, hideKeys) }
                if (rows.isEmpty()) rows += LanguageRow.Note(ctx.getString(R.string.no_config_options))
            }
        }

        rows += LanguageRow.Action(
            ACTION_GLOBAL_OPTIONS,
            ctx.getString(R.string.global_options),
            ctx.getString(R.string.settings_global_options_summary),
            true
        )
        if (args.uniqueName == "keyboard-us") {
            rows += LanguageRow.Toggle(
                ACTION_ENGLISH_HABITS,
                ctx.getString(R.string.english_habits_title),
                ctx.getString(R.string.english_habits_summary),
                EnglishHabit.enabled(ctx)
            )
            toggleWriters[ACTION_ENGLISH_HABITS] = { checked ->
                EnglishHabit.setEnabled(requireContext(), checked)
            }
        }
        adapter.submit(rows)
    }

    private fun onAction(id: String) {
        when (id) {
            ACTION_GLOBAL_OPTIONS -> navigate(SettingsRoute.GlobalConfig)
        }
    }

    private fun nextId(name: String): String {
        rowSeq += 1
        return "$name#$rowSeq"
    }

    private fun addRows(
        rows: MutableList<LanguageRow>,
        cfg: RawConfig?,
        descriptor: ConfigDescriptor<*, *>,
        hideKeys: Boolean
    ) {
        if (hideKeys && ConfigType.pretty(descriptor.ty).contains("Key")) return
        when (descriptor) {
            is ConfigCustom -> {
                rows += LanguageRow.Header(descriptor.description ?: descriptor.name)
                val subCfg = cfg?.findByName(descriptor.name)
                descriptor.customTypeDef?.values?.forEach { addRows(rows, subCfg, it, hideKeys) }
            }
            is ConfigBool -> {
                val id = nextId(descriptor.name)
                val current = cfg?.findByName(descriptor.name)?.value == "True"
                rows += LanguageRow.Toggle(
                    id,
                    descriptor.title(),
                    descriptor.summary(),
                    current
                )
                toggleWriters[id] = { checked ->
                    cfg?.getOrCreate(descriptor.name)?.value = if (checked) "True" else "False"
                    save()
                }
            }
            is ConfigEnum -> {
                val id = nextId(descriptor.name)
                val values = descriptor.entries
                val labels = descriptor.localizedEntries(values)
                val current = cfg?.findByName(descriptor.name)?.value
                    ?: descriptor.defaultValue
                    ?: values.firstOrNull()
                    .orEmpty()
                rows += LanguageRow.Choice(
                    id,
                    descriptor.title(),
                    descriptor.summary(),
                    labels.getOrNull(values.indexOf(current)) ?: current
                )
                choiceHandlers[id] = { showChoiceDialog(descriptor, cfg, values, labels, current) }
            }
            is ConfigInt -> {
                val id = nextId(descriptor.name)
                val current = cfg?.findByName(descriptor.name)?.value?.toIntOrNull()
                    ?: descriptor.defaultValue
                    ?: 0
                rows += LanguageRow.Choice(
                    id,
                    descriptor.title(),
                    descriptor.summary(),
                    current.toString()
                )
                choiceHandlers[id] = { showIntDialog(descriptor, cfg, current) }
            }
            is ConfigString -> {
                val id = nextId(descriptor.name)
                val current = cfg?.findByName(descriptor.name)?.value
                    ?: descriptor.defaultValue
                    .orEmpty()
                rows += LanguageRow.Choice(
                    id,
                    descriptor.title(),
                    descriptor.summary(),
                    current
                )
                choiceHandlers[id] = { showStringDialog(descriptor, cfg, current) }
            }
            is ConfigKey -> {
                val id = nextId(descriptor.name)
                val current = cfg?.findByName(descriptor.name)?.value
                    ?: descriptor.defaultValue
                    .orEmpty()
                rows += LanguageRow.Choice(
                    id,
                    descriptor.title(),
                    descriptor.summary(),
                    runCatching { Key.parse(current).localizedString }
                        .getOrElse { requireContext().getString(R.string.none) }
                )
                choiceHandlers[id] = { showKeyDialog(descriptor, cfg, current) }
            }
            is ConfigExternal -> {
                val id = nextId(descriptor.name)
                rows += LanguageRow.Action(
                    id,
                    descriptor.title(),
                    descriptor.summary(),
                    true
                )
                val route = descriptor.route()
                choiceHandlers[id] = {
                    if (route != null) {
                        navigate(route)
                    } else {
                        requireContext().toast(R.string.unimplemented_type)
                    }
                }
            }
            is ConfigList -> {
                val id = nextId(descriptor.name)
                if (descriptor.ty.subtype in SUPPORTED_LIST_SUBTYPES) {
                    rows += LanguageRow.Action(id, descriptor.title(), descriptor.summary(), true)
                    choiceHandlers[id] = { openListConfig(cfg, descriptor) }
                } else {
                    rows += LanguageRow.Action(id, descriptor.title(), descriptor.summary(), true)
                    choiceHandlers[id] = { requireContext().toast(R.string.unimplemented_type) }
                }
            }
            is ConfigEnumList -> {
                val id = nextId(descriptor.name)
                rows += LanguageRow.Action(id, descriptor.title(), descriptor.summary(), true)
                choiceHandlers[id] = { openListConfig(cfg, descriptor) }
            }
        }
    }

    private fun navigate(route: SettingsRoute): Boolean = try {
        navigateWithAnim(route)
        true
    } catch (e: Exception) {
        Timber.w(e, "Unable to navigate(route=$route)")
        false
    }

    private fun openListConfig(cfg: RawConfig?, descriptor: ConfigDescriptor<*, *>) {
        val target = cfg ?: RawConfig()
        if (!navigate(SettingsRoute.ListConfig(target, descriptor))) return
        parentFragmentManager.setFragmentResultListener(descriptor.name, this) { _, bundle ->
            target.subItems = bundle.parcelableArray(descriptor.name)
            save()
            rebuild()
        }
    }

    private fun ConfigDescriptor<*, *>.title(): String {
        val localized = if (isRime) RimeConfigLocalizer.title(requireContext(), name) else null
        return localized ?: description ?: name
    }

    private fun ConfigDescriptor<*, *>.summary(): String? {
        val fallback = tooltip
        return if (isRime) RimeConfigLocalizer.summary(requireContext(), name, fallback) else fallback
    }

    private fun ConfigDescriptor<*, *>.localizedEntries(entries: List<String>): List<String> {
        val enum = this as? ConfigEnum
        val native = enum?.entriesI18n?.takeIf { it.size == entries.size }
        val base = (native ?: entries).takeIf { it.isNotEmpty() } ?: entries
        if (!isRime) return base
        return RimeConfigLocalizer.entries(requireContext(), name, base)
    }

    private fun showChoiceDialog(
        descriptor: ConfigEnum,
        cfg: RawConfig?,
        values: List<String>,
        labels: List<String>,
        current: String
    ) {
        val checked = values.indexOf(current).coerceAtLeast(0)
        glassDialogBuilder(requireContext())
            .setTitle(descriptor.title())
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                cfg?.getOrCreate(descriptor.name)?.value = values[which]
                dialog.dismiss()
                save()
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showIntDialog(descriptor: ConfigInt, cfg: RawConfig?, current: Int) {
        val min = descriptor.intMin
        val max = descriptor.intMax
        if (min != null && max != null && max - min <= 100) {
            showSliderDialog(descriptor, cfg, current.coerceIn(min, max), min, max)
        } else {
            showNumberDialog(descriptor, cfg, current, min, max)
        }
    }

    private fun showSliderDialog(
        descriptor: ConfigInt,
        cfg: RawConfig?,
        current: Int,
        min: Int,
        max: Int
    ) {
        val ctx = requireContext()
        val value = TextView(ctx).apply {
            text = current.toString()
            textSize = 16f
            setPadding(dp(24), dp(4), dp(24), 0)
        }
        val bar = Slider(ctx).apply {
            valueFrom = min.toFloat()
            valueTo = max.toFloat()
            // Discrete steps only for short ranges; a step per unit across a 100-unit range
            // turns the track into a dotted mess without adding any information.
            stepSize = if (max - min <= 10) 1f else 0f
            setValue(current.toFloat())
            setPadding(dp(24), 0, dp(24), 0)
        }
        bar.addOnChangeListener { _, v, _ -> value.text = v.roundToInt().toString() }
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(value)
            addView(bar)
        }
        glassDialogBuilder(ctx)
            .setTitle(descriptor.title())
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                cfg?.getOrCreate(descriptor.name)?.value = bar.value.roundToInt().toString()
                save()
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showNumberDialog(
        descriptor: ConfigInt,
        cfg: RawConfig?,
        current: Int,
        min: Int?,
        max: Int?
    ) {
        val ctx = requireContext()
        val input = EditText(ctx).apply {
            setText(current.toString())
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
        }
        glassDialogBuilder(ctx)
            .setTitle(descriptor.title())
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val parsed = input.text.toString().trim().toIntOrNull() ?: return@setPositiveButton
                var next = parsed
                if (min != null) next = next.coerceAtLeast(min)
                if (max != null) next = next.coerceAtMost(max)
                cfg?.getOrCreate(descriptor.name)?.value = next.toString()
                save()
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showStringDialog(descriptor: ConfigString, cfg: RawConfig?, current: String) {
        val ctx = requireContext()
        val input = EditText(ctx).apply {
            setText(current)
            setSelection(text.length)
            setSingleLine(true)
        }
        glassDialogBuilder(ctx)
            .setTitle(descriptor.title())
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                cfg?.getOrCreate(descriptor.name)?.value = input.text.toString()
                save()
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showKeyDialog(descriptor: ConfigKey, cfg: RawConfig?, current: String) {
        val ctx = requireContext()
        val ui = KeyPreferenceUi(ctx).apply { setKey(Key.parse(current)) }
        glassDialogBuilder(ctx)
            .setTitle(descriptor.title())
            .setView(ui.root)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                cfg?.getOrCreate(descriptor.name)?.value = ui.lastKey.portableString
                save()
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun ConfigExternal.route(): SettingsRoute? = when (knownType) {
        ConfigExternal.ETy.PinyinDict -> SettingsRoute.PinyinDict("")
        ConfigExternal.ETy.Punctuation -> SettingsRoute.Punctuation(
            description ?: name,
            uri?.substringAfterLast('/')
        )
        ConfigExternal.ETy.Chttrans -> SettingsRoute.AddonConfig(description ?: name, "chttrans")
        ConfigExternal.ETy.TableGlobal -> SettingsRoute.AddonConfig(description ?: name, "table")
        ConfigExternal.ETy.AndroidTable -> SettingsRoute.TableInputMethods
        ConfigExternal.ETy.PinyinCustomPhrase -> SettingsRoute.PinyinCustomPhrase
        ConfigExternal.ETy.RimeUserDataDir, null -> null
    }

    /**
     * The daemon expects the `cfg` subtree on its own; the wrapper returned by [getImConfig]
     * also carries `desc`, and sending that back makes the addon reject the whole update.
     * Writes go through `runIfReady` so an in-flight save survives the page being popped
     * right after a toggle.
     */
    private fun save() {
        if (!configLoaded) return
        val cfg = raw?.findByName("cfg") ?: return
        viewModel.fcitx.runIfReady { setImConfig(args.uniqueName, cfg) }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val ACTION_GLOBAL_OPTIONS = "im-global-options"
        const val ACTION_ENGLISH_HABITS = "im-english-habits"

        /** Keep in sync with ListFragment.supportedSubtypes. */
        val SUPPORTED_LIST_SUBTYPES = listOf(
            ConfigType.TyEnum,
            ConfigType.TyString,
            ConfigType.TyInt,
            ConfigType.TyBool,
            ConfigType.TyKey
        )
    }
}
