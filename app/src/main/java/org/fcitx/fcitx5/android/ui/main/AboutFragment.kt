/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.ImageView
import android.widget.TextView
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.utils.Const
import org.fcitx.fcitx5.android.utils.addCategory
import org.fcitx.fcitx5.android.utils.addPreference
import org.fcitx.fcitx5.android.utils.formatDateTime
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import androidx.preference.PreferenceGroup

class AboutFragment : PaddingPreferenceFragment() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            // Brand header: existing launcher artwork, app name and version, no new image assets.
            addPreference(object : Preference(context) {
                init {
                    layoutResource = R.layout.settings_about_header
                    isSelectable = false
                    isPersistent = false
                }

                override fun onBindViewHolder(holder: PreferenceViewHolder) {
                    super.onBindViewHolder(holder)
                    holder.isDividerAllowedAbove = false
                    holder.isDividerAllowedBelow = false
                    holder.itemView.findViewById<ImageView>(R.id.about_app_icon)
                        ?.setImageResource(R.drawable.app_icon_full)
                    holder.itemView.findViewById<TextView>(R.id.about_app_name)
                        ?.text = context.getString(R.string.app_name)
                    holder.itemView.findViewById<TextView>(R.id.about_app_version)
                        ?.text = context.getString(R.string.settings_about_version_format, org.fcitx.fcitx5.android.data.update.AndroidRelease.installedLabel)
                }
            })
            if (DeveloperSupportSheet.available(context)) {
                addPreference(R.string.support_developer) {
                    if (!childFragmentManager.isStateSaved && childFragmentManager.findFragmentByTag("support") == null) {
                        DeveloperSupportSheet().show(childFragmentManager, "support")
                    }
                }
            }
            addPreference(R.string.settings_about_feedback, R.string.settings_about_feedback_summary) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Const.feedbackUrl)))
            }
            addPreference(R.string.i18n_license_title) {
                navigateWithAnim(SettingsRoute.AppLicenses)
            }
            addPreference(R.string.source_code, R.string.github_repo) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Const.githubRepo)))
            }
            addCategory(R.string.version) {
                isIconSpaceReserved = false
                addPreference(R.string.migration_backup) {
                    navigateWithAnim(SettingsRoute.BackupRestore)
                }
                addPreference(UpdatePreference(this@AboutFragment))
                val notes = requireContext().assets.open("release-notes.txt").bufferedReader().use { it.readText() }
                addInfo(R.string.update_notes, notes.substringAfter('\n').trim())
                addInfo(R.string.build_time, formatDateTime(BuildConfig.BUILD_TIME))
            }
        }
    }

    private fun PreferenceGroup.addInfo(label: Int, value: String) {
        addPreference(Preference(context).apply {
            setTitle(label)
            summary = value
            isSelectable = false
            isPersistent = false
            isIconSpaceReserved = false
        })
    }
}
