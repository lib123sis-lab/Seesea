/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.design

/**
 * AES-1: single source of truth for the keyboard chrome and settings geometry.
 *
 * Values are raw dp/sp/ms so call sites keep using splitties' dp/sp helpers. Colors are
 * deliberately absent: they stay in [org.fcitx.fcitx5.android.data.theme.Theme] so light,
 * dark and custom themes keep working without a second palette.
 */
object DesignTokens {

    /** Horizontal/vertical rhythm shared by toolbar rows, candidate chrome and setting cards. */
    object Spacing {
        const val xxs = 2
        const val xs = 4
        const val sm = 8
        const val candidateChip = xs + xxs
        const val md = 12
        const val lg = 16
        const val xl = 24
        const val xxl = 32
    }

    /** Corner radii. Keep in sync with [org.fcitx.fcitx5.android.ui.common.SettingsGlassDecoration]. */
    object Radius {
        const val chip = 8
        const val card = 12
        const val capsule = 16
        const val cardExpanded = 20
        const val settingsCard = 24
        const val dialog = 24
    }

    /** Sizes that are part of the touch-target contract, not just visual preference. */
    object Size {
        const val touchTarget = 48
        const val candidateMinWidth = 40
        const val candidateRowHeight = 40
        const val gridIcon = 26
        const val divider = 1
    }

    /** Type scale used by candidate text, labels and settings text. */
    object Type {
        const val candidateSp = 20f
        const val bodySp = 14f
        const val labelSp = 12f
        const val titleSp = 18f
    }

    /** Interaction timing. [MotionSpec] adds the reduce-motion policy on top of these. */
    object Motion {
        const val pressMs = 90L
        const val fastMs = 120L
        const val normalMs = 180L
        const val slowMs = 240L
        const val dialogMs = 200L
        const val toastMs = 2000L
    }

    /** Semantic haptic strengths; 0 disables the feedback, 1 is the platform default. */
    object Haptic {
        const val light = 0.35f
        const val medium = 0.6f
        const val strong = 1f
    }
}
