/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.ui.main.settings.widgets.settingsSwitch

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.ui.main.settings.documentStartFolder
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceViewHolder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.backup.AutoExportPrefs
import org.fcitx.fcitx5.android.data.backup.AutoExportDownloads
import org.fcitx.fcitx5.android.data.backup.AutoExportScheduler
import org.fcitx.fcitx5.android.data.backup.AutoExportTree
import org.fcitx.fcitx5.android.data.backup.AppPreferencePack
import org.fcitx.fcitx5.android.data.backup.RestoredFolder
import org.fcitx.fcitx5.android.ui.common.ErrorPresenter
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment

/**
 * 备份与恢复：导入 / 导出 / 自动备份。
 */
class BackupRestoreFragment : PaddingPreferenceFragment() {
    override val compactPreferenceRows = true


    private lateinit var modularImport: ModularBackupImport
    private lateinit var modularExport: ModularBackupExport

    private var autoExportLocation: Preference? = null
    private var autoExportLocationReset: Preference? = null
    private var autoExportEnabled: androidx.preference.SwitchPreferenceCompat? = null
    private val scheduleListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in setOf("enabled", "period", "retention_days", RestoredFolder.HINT)) refreshSchedule()
    }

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
            RestoredFolder.BACKUP.clear(ctx)
            AutoExportPrefs.setLastWriteError(ctx, null)
            refreshAutoExportLocation()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        modularImport = ModularBackupImport(this)
        modularExport = ModularBackupExport(this)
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
        fun retentionLabel(days: Int) = getString(R.string.i18n_settings_auto_export_days, days)
        autoExport.addPreference(ctx.settingsSwitch(
            "auto_export_enabled", R.string.i18n_settings_auto_export_enabled, AutoExportPrefs.enabled(ctx)
        ) { enabled ->
            AutoExportPrefs.setEnabled(ctx, enabled)
            AutoExportScheduler.sync(ctx)
            true
        }.also { autoExportEnabled = it })
        autoExport.addPreference(Preference(ctx).apply {
            key = "auto_export_location"
            title = getString(R.string.i18n_settings_auto_export_location)
            isSingleLineTitle = false
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                viewLifecycleOwner.lifecycleScope.launch {
                    pickAutoExportDirectory.launch(documentStartFolder(AutoExportPrefs.customDirectory(ctx)))
                }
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
                RestoredFolder.BACKUP.clear(ctx)
                AutoExportPrefs.setLastWriteError(ctx, null)
                refreshAutoExportLocation()
                true
            }
            autoExportLocationReset = this
        })
        autoExport.addPreference(androidx.preference.ListPreference(ctx).apply {
            key = "auto_export_period"
            isIconSpaceReserved = false
            title = getString(R.string.i18n_settings_auto_export_period)
            isPersistent = false
            entries = arrayOf(
                getString(R.string.i18n_settings_auto_export_period_daily),
                getString(R.string.i18n_settings_auto_export_period_weekly),
                getString(R.string.i18n_settings_auto_export_period_monthly)
            )
            entryValues = arrayOf("DAILY", "WEEKLY", "MONTHLY")
            setOnPreferenceChangeListener { _, value ->
                AutoExportPrefs.setPeriod(ctx, AutoExportPrefs.Period.valueOf(value as String))
                AutoExportScheduler.sync(ctx)
                true
            }
        })
        autoExport.addPreference(androidx.preference.ListPreference(ctx).apply {
            key = "auto_export_retention"
            isIconSpaceReserved = false
            title = getString(R.string.i18n_settings_auto_export_retention)
            isPersistent = false
            entries = AppPreferencePack.retentionOptions.map { retentionLabel(it) }.toTypedArray()
            entryValues = AppPreferencePack.retentionOptions.map { it.toString() }.toTypedArray()
            setOnPreferenceChangeListener { _, value ->
                val days = (value as String).toIntOrNull() ?: 14
                AutoExportPrefs.setRetentionDays(ctx, days)
                true
            }
        })
        refreshSchedule()
    }

    override fun onResume() {
        super.onResume()
        requireContext().getSharedPreferences(RestoredFolder.BACKUP.store, Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(scheduleListener)
        refreshSchedule()
    }

    override fun onPause() {
        requireContext().getSharedPreferences(RestoredFolder.BACKUP.store, Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(scheduleListener)
        super.onPause()
    }

    /** An import can finish while the backup page remains visible. Refresh without re-triggering jobs. */
    private fun refreshSchedule() {
        val ctx = context ?: return
        val enabled = AutoExportPrefs.enabled(ctx)
        autoExportEnabled?.isChecked = enabled
        autoExportLocation?.isVisible = enabled
        fun update(key: String, selected: String) {
            findPreference<androidx.preference.ListPreference>(key)?.apply {
                isVisible = enabled
                value = selected
                summary = entry
            }
        }
        update("auto_export_period", AutoExportPrefs.period(ctx).name)
        update("auto_export_retention", AutoExportPrefs.retentionDays(ctx).toString())
        refreshAutoExportLocation()
    }

    /** Keep the path on the location row, even after returning from the system picker. */
    private fun refreshAutoExportLocation() {
        val ctx = context?.applicationContext ?: return
        val custom = AutoExportPrefs.customDirectory(ctx)
        val granted = custom != null && AutoExportTree.hasWriteGrant(ctx, custom)
        val location = when {
            custom == null -> RestoredFolder.BACKUP.summary(ctx, getString(
                R.string.i18n_settings_auto_export_location_default_summary,
                if (AutoExportDownloads.available(ctx)) AutoExportDownloads.PATH else "backups/auto"
            ))

            !granted -> getString(R.string.i18n_settings_auto_export_location_permission_failed)

            else -> getString(
                R.string.i18n_settings_auto_export_location_custom_summary,
                AutoExportTree.pathSummary(ctx, custom, Int.MAX_VALUE)
            )
        }
        autoExportEnabled?.summary = if (AutoExportPrefs.enabled(ctx)) null else location
        val error = AutoExportPrefs.lastWriteError(ctx)
        autoExportLocation?.summary =
            if (error.isNullOrBlank()) location else "$location\n$error"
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
