// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme
object PenguinTheme {
 val Light get()=CharacterMaterialPalette.create("南看海·浅色",false)
 val Dark get()=CharacterMaterialPalette.create("南看海·深色",true)
 fun isPenguin(theme:Theme)=theme.name=="南看海·浅色"||theme.name=="南看海·深色"
}
