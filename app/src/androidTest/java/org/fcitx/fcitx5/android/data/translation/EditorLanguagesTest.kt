// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.translation

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorLanguagesTest {
    @Test fun fullCatalogAndSelfRewriteAreIndependentOfQuickLanguages() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val ctx = object : android.content.ContextWrapper(runner.targetContext) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("test-editor-languages-only", mode)
        }
        val options = HyOptions(ctx)
        val prefs = options.prefs
        // Keep fixture preferences isolated from the user settings.
        try {
            options.select(linkedSetOf("ja", "en"))
            val pill = options.pair
            assertEquals(38, options.editorLanguages.size)
            assertEquals(HyPrompt.languages.indices.toList(), options.editorLanguages)
            for (n in options.editorLanguages) {
                options.setEditorDirection(n, n, false)
                assertEquals(n to n, options.editorPair)
                assertEquals(pill, options.pair)
            }
            options.setEditorDirection(37, 18, true)
            options.select(linkedSetOf("zh", "ko"))
            val restored = HyOptions(ctx)
            assertEquals(37 to 18, restored.editorPair)
            assertEquals(true, restored.editorAuto)
            assertEquals(false, restored.auto())
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
