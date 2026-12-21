/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.ImageView
import android.widget.TextView
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import android.widget.Toast
import androidx.preference.SwitchPreferenceCompat
import org.fcitx.fcitx5.android.data.update.UpdateChecks
import org.fcitx.fcitx5.android.ui.common.glassDialogBuilder
import org.fcitx.fcitx5.android.utils.LongClickPreference
import org.fcitx.fcitx5.android.utils.setup
import org.fcitx.fcitx5.android.utils.addCategory
import org.fcitx.fcitx5.android.utils.addPreference
import org.fcitx.fcitx5.android.utils.formatDateTime
import org.fcitx.fcitx5.android.utils.settingsNavigationSource
import org.fcitx.fcitx5.android.utils.sectionEntryMotion
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import androidx.preference.PreferenceGroup

class AboutFragment : PaddingPreferenceFragment() {

    // Compact only this screen. Keep wrapping and a 48 dp target at large font scales.
    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val density = resources.displayMetrics.density
        val hit = resources.getDimensionPixelSize(R.dimen.seesea_touch_target)
        listView.addOnChildAttachStateChangeListener(object : androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewDetachedFromWindow(view: android.view.View) = Unit
            override fun onChildViewAttachedToWindow(view: android.view.View) {
                val title = view.findViewById<TextView>(android.R.id.title) ?: return
                val detail = view.findViewById<TextView>(android.R.id.summary) ?: return
                val block = title.parent as? android.widget.RelativeLayout ?: return
                val inset = (4 * density + .5f).toInt()
                view.minimumHeight = hit
                block.minimumHeight = hit
                block.setPaddingRelative(block.paddingStart, inset, block.paddingEnd, inset)
                title.textSize = 17f
                detail.textSize = 14f
            }
        })
    }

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
            val website = "https://lib123sis-lab.github.io/Seesea/"
            val repo = "https://github.com/lib123sis-lab/Seesea"
            addPreference(LongClickPreference(context).apply {
                setup(context.getString(R.string.seesea_site), website) { openLink(website) }
                setOnPreferenceLongClickListener { copyLink(website) }
            })
            addPreference(R.string.settings_about_feedback, "lib123ai@outlook.com") {
                openLink("$repo/issues")
            }
            addPreference(R.string.i18n_license_title) {
                this@AboutFragment.settingsNavigationSource()?.navigate(SettingsRoute.AppLicenses, sectionEntryMotion)
            }
            addPreference(R.string.seesea_repository, R.string.github_repo) { openLink(repo) }
            if (DeveloperSupportSheet.available(context)) {
                addPreference(R.string.support_developer) {
                    if (!childFragmentManager.isStateSaved && childFragmentManager.findFragmentByTag("support") == null) {
                        DeveloperSupportSheet().show(childFragmentManager, "support")
                    }
                }
            }
            addCategory(R.string.version) {
                isIconSpaceReserved = false
                addPreference(UpdatePreference(this@AboutFragment))
                addAutomaticChecks()
                addInfo(R.string.build_time, formatDateTime(BuildConfig.BUILD_TIME))
            }
        }
    }

    private fun openLink(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: android.content.ActivityNotFoundException) {
            copyLink(url)
        }
    }

    private fun copyLink(url: String) {
        requireContext().getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText("Seesea", url)) ?: return
        if (android.os.Build.VERSION.SDK_INT < 33)
            Toast.makeText(requireContext(), R.string.hy_copied, Toast.LENGTH_SHORT).show()
    }

    private fun PreferenceGroup.addAutomaticChecks() {
        val choices = UpdateChecks.periods
        val labels = choices.map { context.getString(R.string.check_days, it) }.toTypedArray()
        val frequency = Preference(context).apply {
            isPersistent = false
            isIconSpaceReserved = false
            isVisible = UpdateChecks.enabled(context)
            setTitle(R.string.check_frequency)
            summary = labels[choices.indexOf(UpdateChecks.days(context))]
            setOnPreferenceClickListener {
                glassDialogBuilder(context).setTitle(title)
                    .setSingleChoiceItems(labels, choices.indexOf(UpdateChecks.days(context))) { dialog, index ->
                        UpdateChecks.configure(context, true, choices[index])
                        summary = labels[index]
                        dialog.dismiss()
                    }.setNegativeButton(android.R.string.cancel, null).show()
                true
            }
        }
        addPreference(SwitchPreferenceCompat(context).apply {
            isPersistent = false
            isIconSpaceReserved = false
            setTitle(R.string.check_automatically)
            isChecked = UpdateChecks.enabled(context)
            setOnPreferenceChangeListener { _, value ->
                UpdateChecks.configure(context, value as Boolean, UpdateChecks.days(context))
                frequency.isVisible = value
                true
            }
        })
        addPreference(frequency)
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
