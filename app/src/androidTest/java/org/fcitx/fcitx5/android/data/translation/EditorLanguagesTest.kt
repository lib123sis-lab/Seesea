// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorLanguagesTest {
    @Test fun sharedFullCatalogAndIndependentDirections() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val ctx = object : android.content.ContextWrapper(runner.targetContext) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("test-editor-languages-only", mode)
        }
        val options = HyOptions(ctx)
        val prefs = options.prefs
        // Keep fixture preferences isolated from the user settings.
        try {
            prefs.edit().putString("order", "ja,en").apply()
            val pill = options.pair
            assertEquals(HyPrompt.languages.size, options.languageOrder.size)
            assertEquals(listOf(2, 1), options.languageOrder.take(2))
            for (n in options.languageOrder) {
                options.setEditorDirection(n, n, false)
                assertEquals(n to n, options.editorPair)
                assertEquals(pill, options.pair)
            }
            options.setEditorDirection(37, 18, true)
            options.setOrder(HyPrompt.languages.reversed().toCollection(linkedSetOf()))
            val restored = HyOptions(ctx)
            assertEquals(37 to 18, restored.editorPair)
            assertEquals(HyPrompt.languages.indices.reversed().toList(), restored.languageOrder)
            assertEquals(true, restored.editorAuto)
            assertEquals(false, restored.auto())
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
