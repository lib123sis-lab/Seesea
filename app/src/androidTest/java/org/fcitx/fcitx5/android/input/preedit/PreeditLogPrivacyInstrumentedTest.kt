/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

import android.view.ContextThemeWrapper
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.plusAssign
import org.mechdancer.dependency.manager.wrapToUniqueComponent
import timber.log.Timber

/** Run only on a disposable test installation, never alongside a live personal IME session. */
class PreeditLogPrivacyInstrumentedTest {
    @Test fun renderingAndSuppressingSyntheticPreeditNeverLogsItsText() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val messages = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                synchronized(messages) { messages.add(message) }
            }
        }
        instrumentation.runOnMainSync {
            val candidates = Class.forName("org.fcitx.fcitx5.android.input.candidates.NineKeyLocalCandidates")
            val candidatesInstance = candidates.getField("INSTANCE").get(null)
            val lifecycle = Class.forName("org.fcitx.fcitx5.android.input.preedit.PreeditLifecycle")
            val lifecycleInstance = lifecycle.getField("INSTANCE").get(null)
            val listenerField = candidates.getDeclaredField("preeditListener")
            listenerField.isAccessible = true
            val oldListener = listenerField.get(null)
            Timber.plant(tree)
            try {
                val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_InputViewTheme)
                val scope = DynamicScope()
                scope += context.wrapToUniqueComponent()
                scope += ThemeManager.activeTheme.wrapToUniqueComponent()
                val component = PreeditComponent()
                scope += component
                candidates.getMethod("setPreedit", String::class.java).invoke(candidatesInstance, null as Any?)
                lifecycle.getMethod("onInputStart", java.lang.Long.TYPE).invoke(lifecycleInstance, System.currentTimeMillis())
                fun panel(text: String): FcitxEvent.InputPanelEvent.Data {
                    val formatted = FormattedText(arrayOf(text), intArrayOf(0), text.length)
                    return FcitxEvent.InputPanelEvent.Data(formatted, FormattedText.Empty, FormattedText.Empty)
                }
                component.onInputPanelUpdate(panel("syntheticHiddenSecret"))
                lifecycle.getMethod("onCompositionApplied", CharSequence::class.java).invoke(lifecycleInstance, "syntheticVisibleSecret")
                component.onPreeditEmptyStateUpdate(false)
                assertFalse("The empty-state transition must not repaint the previous panel", component.ui.visible)
                component.onInputPanelUpdate(panel("syntheticVisibleSecret"))
                assertTrue(component.ui.visible)
                assertTrue(messages.any { it.contains("preedit-gate") })
                assertTrue(messages.any { it.contains("preedit-render") })
                assertFalse(messages.any { it.contains("syntheticHiddenSecret") || it.contains("syntheticVisibleSecret") })
                lifecycle.getMethod("onCompositionApplied", CharSequence::class.java).invoke(lifecycleInstance, "中国人m")
                component.onInputPanelUpdate(panel("中国人m"))
                val presented = (component.ui.root as android.view.ViewGroup).getChildAt(0) as android.widget.TextView
                org.junit.Assert.assertEquals("Only the uncommitted spelling belongs in the preview", "m", presented.text.toString())
            } finally {
                Timber.uproot(tree)
                listenerField.set(null, oldListener)
                lifecycle.getMethod("onInputFinish", java.lang.Long.TYPE).invoke(lifecycleInstance, System.currentTimeMillis())
            }
        }
    }
}
