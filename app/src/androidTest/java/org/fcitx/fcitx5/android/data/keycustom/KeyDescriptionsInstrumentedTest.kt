// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.keycustom

import org.fcitx.fcitx5.android.input.keycustom.KeyCatalog
import org.fcitx.fcitx5.android.input.keycustom.KeyDescriptions
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TtsSpan
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.toolbar.LiftTools
import org.fcitx.fcitx5.android.utils.withAppLocale
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeyDescriptionsInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext.withAppLocale()

    @Test fun candidateKeepsPositionAndSpeechSpanBeforeOrderedGestureDescriptions() {
        val key = KeyRef("bar", "words")
        val speech = TtsSpan.VerbatimBuilder("sample").build()
        val native = SpannableString("sample 2/5").apply {
            setSpan(speech, 0, 6, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        assertSame(native, KeyDescriptions.describe(context, key, native, emptyMap()))
        assertNull(KeyDescriptions.describe(context, key, null, emptyMap()))
        val rules = linkedMapOf<KeyGesture, KeyBinding>(
            KeyGesture.Multi(5) to KeyBinding.Text("fifth"),
            KeyGesture.HOLD to KeyBinding.Off,
            KeyGesture.Multi(3) to KeyBinding.Text("third"),
            KeyGesture.TAP to KeyBinding.Tool(KeyCommands.SELECT_ALL)
        )
        val result = KeyDescriptions.describe(context, key, native, rules) as Spanned
        assertEquals(0, result.getSpanStart(speech))
        assertEquals(6, result.getSpanEnd(speech))
        assertTrue(result.startsWith(native))
        var offset = native.length
        for (gesture in listOf(KeyGesture.TAP, KeyGesture.HOLD, KeyGesture.Multi(3), KeyGesture.Multi(5))) {
            val expected = KeyCatalog.gesture(context, gesture) + " " +
                KeyCatalog.describe(context, KeySlot(key, gesture), rules.getValue(gesture))
            val index = result.indexOf(expected, offset)
            assertTrue(result.toString(), index >= offset)
            offset = index + expected.length
        }
    }

    @Test fun modeShortcutSpeaksTheDestinationAndDrawsDistinctTintedLabels() {
        val key = KeyRef("handwriting", "center")
        val labels = listOf("pinyin_9", "pinyin_26", "english", "ja").map { mode ->
            val id = KeyCommands.MODE_PREFIX + mode
            val rules = mapOf<KeyGesture, KeyBinding>(KeyGesture.TAP to KeyBinding.Tool(id))
            val spoken = requireNotNull(KeyDescriptions.describe(context, key, null, rules))
            assertTrue(spoken.startsWith(KeyCatalog.label(context, key)))
            assertTrue(spoken.contains(context.getString(R.string.keymap_action_mode)))
            assertTrue(spoken.contains(requireNotNull(KeyCommands.label(context, id))))
            val drawable = requireNotNull(LiftTools.drawable(context, id)).mutate()
            assertEquals(drawable.intrinsicWidth, drawable.intrinsicHeight)
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            drawable.setBounds(0, 0, bitmap.width, bitmap.height)
            drawable.setTint(Color.RED)
            drawable.draw(Canvas(bitmap))
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            assertTrue(mode, pixels.any { Color.alpha(it) > 0 && Color.red(it) > Color.blue(it) })
            assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
            bitmap
        }
        labels.forEachIndexed { index, bitmap ->
            assertFalse(labels.take(index).any { it.sameAs(bitmap) })
        }
    }
}
