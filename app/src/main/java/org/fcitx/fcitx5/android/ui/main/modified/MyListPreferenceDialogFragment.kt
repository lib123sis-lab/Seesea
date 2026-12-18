/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.modified

import android.os.Bundle
import android.app.Dialog
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.preference.ListPreference
import androidx.preference.ListPreferenceDialogFragmentCompat
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.PreferenceGlass

class MyListPreferenceDialogFragment : ListPreferenceDialogFragmentCompat() {
    private var glassSurface: GradientDrawable? = null

    override fun onPrepareDialogBuilder(builder: AlertDialog.Builder) {
        glassSurface = PreferenceGlass.prepare(builder)
        val p = preference as ListPreference
        builder.setNeutralButton(R.string.default_) { _, _ ->
            p.restore()
        }
        super.onPrepareDialogBuilder(builder)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        super.onCreateDialog(savedInstanceState).also { dialog ->
            PreferenceGlass.attach(dialog as AlertDialog, glassSurface)
            glassSurface = null
        }

    override fun onBindDialogView(view: View) {
        super.onBindDialogView(view)
        fixDialogMargin(view)
    }

    companion object {
        fun newInstance(key: String): MyListPreferenceDialogFragment {
            val fragment = MyListPreferenceDialogFragment()
            val b = Bundle(1)
            b.putString(ARG_KEY, key)
            fragment.arguments = b
            return fragment
        }
    }
}
