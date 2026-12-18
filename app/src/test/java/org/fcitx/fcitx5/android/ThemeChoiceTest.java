package org.fcitx.fcitx5.android;

import org.fcitx.fcitx5.android.data.theme.ThemeChoice;
import org.junit.Test;
import static org.junit.Assert.*;

/** Guards restoration and the seven old UI selections using their real stored fields. */
public class ThemeChoiceTest {
    @Test public void legacySelectionsKeepAppearance() {
        String[] appearance = {"Auto", "Light", "Dark"};
        for (String value : appearance) {
            assertEquals(1, ThemeChoice.selected(true, "Penguin"));
            assertEquals(1, ThemeChoice.selected(true, "Fox"));
            assertEquals(value, ThemeChoice.choose(0, "Penguin", value).appearance);
            assertEquals(value, ThemeChoice.choose(1, "Fox", value).appearance);
        }
        assertEquals(3, ThemeChoice.selected(false, "Fox"));
    }
    @Test public void originalRestorationKeepsSavedCharacterAndAppearance() {
        ThemeChoice.State restored = ThemeChoice.choose(3, "Fox", "Dark");
        assertFalse(restored.enabled);
        assertEquals("Penguin", restored.mascot);
        assertEquals("Dark", restored.appearance);
        ThemeChoice.State back = ThemeChoice.choose(0, restored.mascot, restored.appearance);
        assertTrue(back.enabled);
        assertEquals("Dark", back.appearance);
    }
    @Test public void switchingCharacterDoesNotForceLightMode() {
        ThemeChoice.State next = ThemeChoice.choose(1, "Fox", "Auto");
        assertTrue(next.enabled);
        assertEquals("Penguin", next.mascot);
        assertEquals("Auto", next.appearance);
    }
    @Test public void legacyBattleCatMigratesAndCanRestoreOriginal() {
        ThemeChoice.State cat = ThemeChoice.choose(2, "Penguin", "Dark");
        assertTrue(cat.enabled);
        assertEquals("Penguin", cat.mascot);
        assertEquals(1, ThemeChoice.selected(true, cat.mascot));
        assertEquals("Dark", cat.appearance);
        ThemeChoice.State original = ThemeChoice.choose(3, cat.mascot, cat.appearance);
        assertFalse(original.enabled);
        assertEquals("Penguin", original.mascot);
        assertEquals(3, ThemeChoice.selected(false, original.mascot));
        assertEquals(1, ThemeChoice.selected(true, "unknown-old-value"));
    }
    @Test(expected = IllegalArgumentException.class) public void invalidChoiceCannotErasePreferences() {
        ThemeChoice.choose(7, "Fox", "Light");
    }
}
