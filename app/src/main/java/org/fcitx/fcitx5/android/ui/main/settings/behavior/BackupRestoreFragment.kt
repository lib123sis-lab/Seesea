/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.fragment.app.activityViewModels
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceViewHolder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.backup.AutoExportPrefs
import org.fcitx.fcitx5.android.data.backup.AutoExportScheduler
import org.fcitx.fcitx5.android.data.backup.AutoExportTree
import org.fcitx.fcitx5.android.ui.common.ErrorPresenter
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.MainViewModel

/**
 * 备份与恢复：导入 / 导出 / 自动备份。
 */
class BackupRestoreFragment : PaddingPreferenceFragment() {
    override val compactPreferenceRows = true

    private val viewModel: MainViewModel by activityViewModels()

    private lateinit var modularImport: ModularBackupImport
    private lateinit var modularExport: ModularBackupExport

    private var autoExportLocation: Preference? = null
    private var autoExportLocationReset: Preference? = null
    private var autoExportEnabled: androidx.preference.SwitchPreferenceCompat? = null

    private val pickAutoExportDirectory =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@registerForActivityResult
            val ctx = requireContext().applicationContext
            val flags =
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val granted = runCatching {
                ctx.contentResolver.takePersistableUriPermission(uri, flags)
            }.isSuccess
            if (!granted || !AutoExportTree.hasWriteGrant(ctx, uri)) {
                ErrorPresenter.toast(
                    ctx,
                    R.string.i18n_settings_auto_export_location_permission_failed,
                    long = true
                )
                return@registerForActivityResult
            }
            AutoExportPrefs.setCustomDirectory(ctx, uri)
            AutoExportPrefs.setLastWriteError(ctx, null)
            refreshAutoExportLocation()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        modularImport = ModularBackupImport(this)
        modularExport = ModularBackupExport(this) { viewModel.fcitx.runOnReady { save() } }
        modularExport.restore(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::modularExport.isInitialized) modularExport.save(outState)
    }

    override fun onDestroyView() {
        if (::modularImport.isInitialized) modularImport.closeUi()
        super.onDestroyView()
    }

    override fun onDestroy() {
        if (::modularImport.isInitialized) modularImport.closeUi()
        if (::modularExport.isInitialized) modularExport.closeUi()
        super.onDestroy()
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val screen = preferenceManager.createPreferenceScreen(requireContext())
        preferenceScreen = screen
        val ctx = requireContext()

        val userData = PreferenceCategory(ctx).apply {
            title = getString(R.string.settings_user_data)
            isIconSpaceReserved = false
        }
        screen.addPreference(userData)
        userData.addPreference(DataRowPreference(ctx).apply {
            title = getString(R.string.settings_import_data)
            summary = getString(R.string.backup_portable_import)
            icon = tintedIcon(ctx, R.drawable.ic_baseline_arrow_downward_24)
            order = 1
            isIconSpaceReserved = true
            setOnPreferenceClickListener { modularImport.showPicker(); true }
        })
        userData.addPreference(DataRowPreference(ctx).apply {
            title = getString(R.string.settings_export_data)
            summary = getString(R.string.backup_portable_export)
            icon = tintedIcon(ctx, R.drawable.ic_baseline_arrow_upward_24)
            order = 2
            isIconSpaceReserved = true
            setOnPreferenceClickListener { modularExport.showModules(); true }
        })

        val autoExport = PreferenceCategory(ctx).apply {
            key = "auto_export"
            title = getString(R.string.i18n_settings_auto_export_title)
            isIconSpaceReserved = false
        }
        screen.addPreference(autoExport)
        fun showSchedule(enabled: Boolean) {
            for (index in 0 until autoExport.preferenceCount) {
                val row = autoExport.getPreference(index)
                if (row.key != "auto_export_enabled") row.isVisible = enabled
            }
            refreshAutoExportLocation()
        }
        fun periodLabel(period: AutoExportPrefs.Period) = when (period) {
            AutoExportPrefs.Period.DAILY -> getString(R.string.i18n_settings_auto_export_period_daily)
            AutoExportPrefs.Period.WEEKLY -> getString(R.string.i18n_settings_auto_export_period_weekly)
            AutoExportPrefs.Period.MONTHLY -> getString(R.string.i18n_settings_auto_export_period_monthly)
        }
        fun retentionLabel(days: Int) = getString(R.string.i18n_settings_auto_export_days, days)
        autoExport.addPreference(androidx.preference.SwitchPreferenceCompat(ctx).apply {
            key = "auto_export_enabled"
            title = getString(R.string.i18n_settings_auto_export_enabled)
            summary = getString(R.string.i18n_settings_auto_export_path, "backups/auto")
            isPersistent = false
            isChecked = AutoExportPrefs.enabled(ctx)
            setOnPreferenceChangeListener { _, value ->
                AutoExportPrefs.setEnabled(ctx, value as Boolean)
                showSchedule(value)
                AutoExportScheduler.sync(ctx)
                true
            }
            autoExportEnabled = this
        })
        autoExport.addPreference(Preference(ctx).apply {
            key = "auto_export_location"
            title = getString(R.string.i18n_settings_auto_export_location)
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                pickAutoExportDirectory.launch(null)
                true
            }
            autoExportLocation = this
        })
        autoExport.addPreference(Preference(ctx).apply {
            key = "auto_export_location_reset"
            title = getString(R.string.i18n_settings_auto_export_location_reset)
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                val flags =
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                AutoExportPrefs.customDirectory(ctx)?.let { uri ->
                    runCatching { ctx.contentResolver.releasePersistableUriPermission(uri, flags) }
                }
                AutoExportPrefs.setCustomDirectory(ctx, null)
                AutoExportPrefs.setLastWriteError(ctx, null)
                refreshAutoExportLocation()
                true
            }
            autoExportLocationReset = this
        })
        autoExport.addPreference(androidx.preference.ListPreference(ctx).apply {
            key = "auto_export_period"
            title = getString(R.string.i18n_settings_auto_export_period)
            isPersistent = false
            entries = arrayOf(
                getString(R.string.i18n_settings_auto_export_period_daily),
                getString(R.string.i18n_settings_auto_export_period_weekly),
                getString(R.string.i18n_settings_auto_export_period_monthly)
            )
            entryValues = arrayOf("DAILY", "WEEKLY", "MONTHLY")
            value = AutoExportPrefs.period(ctx).name
            summary = periodLabel(AutoExportPrefs.period(ctx))
            setOnPreferenceChangeListener { _, value ->
                AutoExportPrefs.setPeriod(ctx, AutoExportPrefs.Period.valueOf(value as String))
                AutoExportScheduler.sync(ctx)
                summary = periodLabel(AutoExportPrefs.period(ctx))
                true
            }
        })
        autoExport.addPreference(androidx.preference.ListPreference(ctx).apply {
            key = "auto_export_retention"
            title = getString(R.string.i18n_settings_auto_export_retention)
            isPersistent = false
            entries = arrayOf(7, 14, 30, 90).map { retentionLabel(it) }.toTypedArray()
            entryValues = arrayOf("7", "14", "30", "90")
            value = AutoExportPrefs.retentionDays(ctx).toString()
            summary = retentionLabel(AutoExportPrefs.retentionDays(ctx))
            setOnPreferenceChangeListener { _, value ->
                val days = (value as String).toIntOrNull() ?: 14
                AutoExportPrefs.setRetentionDays(ctx, days)
                summary = retentionLabel(AutoExportPrefs.retentionDays(ctx))
                true
            }
        })
        showSchedule(AutoExportPrefs.enabled(ctx))
    }

    /** Shows whether automatic exports go to the app folder or a user-selected SAF folder. */
    private fun refreshAutoExportLocation() {
        val ctx = context?.applicationContext ?: return
        val custom = AutoExportPrefs.customDirectory(ctx)
        val granted = custom != null && AutoExportTree.hasWriteGrant(ctx, custom)
        val location = when {
            custom == null -> getString(
                R.string.i18n_settings_auto_export_location_default_summary, "backups/auto"
            )

            !granted -> getString(R.string.i18n_settings_auto_export_location_permission_failed)

            else -> getString(
                R.string.i18n_settings_auto_export_location_custom_summary,
                AutoExportTree.pathSummary(ctx, custom)
            )
        }
        autoExportEnabled?.summary = location
        val locationHint = when {
            custom == null -> getString(R.string.i18n_settings_auto_export_location_hint)
            !granted -> getString(R.string.i18n_settings_auto_export_location_permission_failed)
            else -> getString(
                R.string.i18n_settings_auto_export_location_custom_summary,
                AutoExportTree.pathSummary(ctx, custom)
            )
        }
        val error = AutoExportPrefs.lastWriteError(ctx)
        autoExportLocation?.summary =
            if (error.isNullOrBlank()) locationHint else "$locationHint\n$error"
        autoExportLocationReset?.isVisible = custom != null && AutoExportPrefs.enabled(ctx)
    }

    private class DataRowPreference(context: Context) : Preference(context) {
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val density = holder.itemView.resources.displayMetrics.density
            holder.itemView.minimumHeight = (72 * density).toInt()
        }
    }

    private fun tintedIcon(ctx: Context, res: Int): Drawable? =
        ContextCompat.getDrawable(ctx, res)?.mutate()?.also {
            DrawableCompat.setTint(it, ContextCompat.getColor(ctx, R.color.settings_accent))
        }
}
