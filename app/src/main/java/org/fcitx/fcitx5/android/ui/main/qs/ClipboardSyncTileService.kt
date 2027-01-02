/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.qs

import android.os.Build
import androidx.annotation.RequiresApi
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute

@RequiresApi(Build.VERSION_CODES.N)
class ClipboardSyncTileService : SettingsTileService(
    labelId = R.string.i18n_qs_clipboard_sync_label,
    subtitleId = R.string.nearby_choose,
    iconId = R.drawable.ic_baseline_sync_24,
    route = SettingsRoute.ClipboardSync,
    requestCode = 6501
)
