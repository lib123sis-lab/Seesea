/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.qs

import android.os.Build
import androidx.annotation.RequiresApi
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute

/**
 * MOD-3: entry tile for voice input. A Quick Settings tile cannot start dictation in the IME
 * directly (the IME may not be the active input method and Android does not expose such an
 * intent), so this opens the voice-model/settings entry where the user can enable the feature
 * and learn how to trigger it. See the report's "MOD-3" section for the limitation.
 */
@RequiresApi(Build.VERSION_CODES.N)
class VoiceInputTileService : SettingsTileService(
    labelId = R.string.i18n_qs_voice_label,
    subtitleId = R.string.i18n_qs_voice_subtitle,
    iconId = R.drawable.ic_baseline_keyboard_voice_24,
    route = SettingsRoute.VoiceModels,
    requestCode = 0
)
