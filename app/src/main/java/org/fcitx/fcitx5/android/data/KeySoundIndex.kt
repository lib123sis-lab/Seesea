// SPDX-License-Identifier: LGPL-2.1-or-later
// Preserve the original Procedural Sounds IDs. Credits in assets/licenses/KeySounds.txt.
package org.fcitx.fcitx5.android.data

import org.fcitx.fcitx5.android.R

internal fun proceduralKeySounds() = listOf(
    KeySound("recent/pressSoft", R.string.tone_spring, R.drawable.sound_spring, R.raw.ps_0820),
    KeySound("pool/tap/36", R.string.tone_touch, R.drawable.sound_touch, R.raw.ps_0895),
    KeySound("pool/unsorted/173", R.string.tone_wood, R.drawable.sound_wood, R.raw.ps_1201),
    KeySound("pool/tap/19", R.string.tone_click, R.drawable.sound_click, R.raw.ps_0835),
    KeySound("core/tap", R.string.tone_chime, R.drawable.sound_chime, R.raw.ps_0002),
    KeySound("seed-f/thock-switch", R.string.tone_drum, R.drawable.sound_drum, R.raw.ps_0431),
    KeySound("core/radio", R.string.tone_drop, R.drawable.sound_drop, R.raw.ps_0005),
    KeySound("core/sync", R.string.tone_beads, R.drawable.sound_beads, R.raw.ps_0057),
)
