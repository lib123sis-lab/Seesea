// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main

import android.os.Build
import android.content.DialogInterface
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.common.PreferenceGlass
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Exercises AndroidX-style builders; no real editor data or system settings are changed. */
class PreferenceGlassDialogTest {
    @get:Rule val activityRule = ActivityTestRule(MainActivity::class.java)

    @Test fun preferenceWindowIsFloatingAndTranslucentAndRetainsItsEditor() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        assumeTrue(ThemeManager.glassActive)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val builder = AlertDialog.Builder(activityRule.activity)
            val surface = requireNotNull(PreferenceGlass.prepare(builder))
            val input = EditText(builder.context).apply { setText("synthetic") }
            val dialog = builder.setTitle("synthetic").setView(input).setPositiveButton("OK", null).create()
            PreferenceGlass.attach(dialog, surface)
            try {
                dialog.show()
                val flags = dialog.context.obtainStyledAttributes(intArrayOf(
                    android.R.attr.windowIsFloating, android.R.attr.windowIsTranslucent))
                try {
                    assertTrue(flags.getBoolean(0, false))
                    assertTrue(flags.getBoolean(1, false))
                } finally { flags.recycle() }
                assertTrue(dialog.isShowing)
                assertEquals("synthetic", input.text.toString())
                assertNotNull(dialog.getButton(DialogInterface.BUTTON_POSITIVE))
            } finally { dialog.dismiss() }
        }
    }
}
