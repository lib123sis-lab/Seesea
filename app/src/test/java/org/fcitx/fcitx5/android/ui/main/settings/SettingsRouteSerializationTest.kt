/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings

import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer
import org.junit.Assert.fail
import org.junit.Test

/**
 * 导航图构建时会对每个 `SettingsRoute` 子类取 serializer
 * （`NavDestinationBuilder` 的 route 参数），漏标 `@Serializable`
 * 会直接抛 `SerializationException`，且只有真正启动 Activity 才会暴露。
 * 这里在 JVM 测试里复现同一件事，避免再次出现「全量单测绿、装上就崩」。
 */
class SettingsRouteSerializationTest {

    @OptIn(InternalSerializationApi::class)
    @Test
    fun everyRouteHasASerializer() {
        val missing = SettingsRoute::class.sealedSubclasses
            .filter { runCatching { it.serializer() }.isFailure }
            .map { it.simpleName ?: it.toString() }
        if (missing.isNotEmpty()) {
            fail("Routes missing @Serializable: $missing")
        }
    }
}
