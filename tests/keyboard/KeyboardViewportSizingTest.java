// SPDX-License-Identifier: LGPL-2.1-or-later
import org.fcitx.fcitx5.android.input.adaptive.KeyboardViewportSizing;

public final class KeyboardViewportSizingTest {
    private static int checked;
    private static void check(String label, KeyboardViewportSizing.Size s, int h, int side, int bottom, boolean compact) {
        if (s.keyboardHeightPx != h || s.sidePaddingPx != side || s.bottomPaddingPx != bottom || s.compact != compact)
            throw new AssertionError(label + ": height=" + s.keyboardHeightPx + " side=" + s.sidePaddingPx
                    + " bottom=" + s.bottomPaddingPx + " compact=" + s.compact);
        checked++;
    }
    private static KeyboardViewportSizing.Size size(int displayW, int measuredW, int configW,
            int displayH, int configH, int percent, int side, int bottom) {
        return KeyboardViewportSizing.resolve(displayW, measuredW, configW, displayH, configH, percent, side, bottom);
    }
    public static void main(String[] args) {
        check("normal portrait", size(1080, 1080, 1080, 2400, 2200, 30, 24, 18), 720, 24, 18, false);
        check("normal landscape", size(2400, 2400, 2400, 1080, 1000, 49, 96, 60), 529, 96, 60, false);
        check("unchanged full screen defaults", size(720, 720, 720, 1600, 1500, 30, 0, 0), 480, 0, 0, false);
        check("small portrait phone full width", size(640, 640, 640, 1400, 1300, 30, 0, 0), 420, 0, 0, false);
        check("slight inset no sudden resize", size(1000, 900, 1000, 2000, 1800, 30, 20, 10), 600, 20, 10, false);
        check("threshold exact 82 pct", size(1000, 820, 1000, 2000, 1800, 30, 20, 10), 600, 20, 10, false);
        check("threshold below 82 pct", size(1000, 819, 1000, 2000, 1800, 30, 40, 40), 600, 40, 32, true);
        check("narrow measured width", size(1200, 600, 1200, 2400, 1200, 30, 80, 60), 492, 36, 24, true);
        // Configuration width can reflect display scaling rather than an actual constrained surface.
        check("narrow config width", size(1200, 1200, 600, 2400, 1200, 30, 80, 60), 720, 80, 60, false);
        check("both constrained", size(1200, 700, 600, 2400, 1200, 30, 80, 60), 574, 42, 28, true);
        check("config height limit", size(1200, 600, 1200, 2400, 320, 30, 80, 60), 208, 36, 24, true);
        check("custom low user height retained", size(1200, 600, 1200, 2400, 1200, 10, 80, 60), 240, 36, 24, true);
        check("zero side padding preserved", size(1200, 600, 1200, 2400, 1200, 30, 0, 0), 492, 0, 0, true);
        check("short landscape window", size(2400, 1200, 2400, 1080, 600, 49, 0, 32), 390, 0, 32, true);
        check("invalid measured width ignored", size(1080, 0, 1080, 2400, 2200, 30, 24, 18), 720, 24, 18, false);
        check("invalid config width ignored", size(1200, 600, 0, 2400, 1200, 30, 80, 60), 492, 36, 24, true);
        check("negative side bottom sanitized", size(1200, 600, 1200, 2400, 1200, 30, -3, -5), 492, 0, 0, true);
        check("under-range height clamped", size(1080, 1080, 1080, 2400, 2200, -10, 0, 0), 240, 0, 0, false);
        check("over-range height clamped", size(1080, 1080, 1080, 2400, 2200, 150, 0, 0), 2160, 0, 0, false);
        check("invalid config height ignored", size(1200, 600, 1200, 2400, 0, 30, 80, 60), 492, 36, 24, true);
        check("wide arithmetic", size(Integer.MAX_VALUE, 1000000000, Integer.MAX_VALUE,
                Integer.MAX_VALUE, Integer.MAX_VALUE, 90, Integer.MAX_VALUE, Integer.MAX_VALUE),
                820000000, 60000000, 40000000, true);
        int compact = KeyboardViewportSizing.compactWidthPx(1600, 2f);
        if (compact >= 1600 || compact < 680 || compact > 1120)
            throw new AssertionError("Tablet compact width not bounded: " + compact);
        checked++;
        int narrow = KeyboardViewportSizing.compactWidthPx(600, 2f);
        if (narrow != 560) throw new AssertionError("Compact width should leave 20dp of horizontal travel");
        checked++;
        int large = KeyboardViewportSizing.compactWidthPx(3000, 2f);
        if (large != 1120) throw new AssertionError("Large tablet compact key width should cap at 560dp");
        checked++;
        KeyboardViewportSizing.Size mini = KeyboardViewportSizing.resolve(1600, compact, 1600,
            2500, 2000, 30, 80, 60);
        KeyboardViewportSizing.Size actuallySmall = KeyboardViewportSizing.manualCompact(mini, compact);
        if (!actuallySmall.compact || actuallySmall.keyboardHeightPx >= 750
                || actuallySmall.keyboardHeightPx >= mini.keyboardHeightPx)
            throw new AssertionError("Explicit small-window mode must reduce height as well as width");
        checked++;
        if (actuallySmall.bottomPaddingPx != 0)
            throw new AssertionError("Floating keyboard must not paint a navigation/padding band under keys");
        checked++;
        // A shortened window must reserve the actual preedit, toolbar, handle and expanded panel.
        if (KeyboardViewportSizing.floatingKeysHeightPx(700, 0, 40, 48, 48, 100, 120, 600) != 464)
            throw new AssertionError("Floating keyboard exceeds available height when tool panel expands");
        if (KeyboardViewportSizing.floatingKeysHeightPx(700, 0, 40, 0, 48, 0, 120, 600) != 600)
            throw new AssertionError("Hidden toolbar should not consume height");
        if (KeyboardViewportSizing.floatingKeysHeightPx(0, 0, 0, 48, 48, 0, 120, 350) != 350)
            throw new AssertionError("Before measurement, retain requested height until a real viewport exists");
        if (KeyboardViewportSizing.floatingKeysHeightPx(250, 20, 40, 48, 48, 40, 120, 600) != 54)
            throw new AssertionError("Constrained viewport should reduce height below nominal minimum");
        checked += 4;
        // A short floating viewport should give the handle's spare height to
        // the keys without removing the candidates, preedit or tool panel.
        if (KeyboardViewportSizing.floatingHandleHeightPx(0, 0, 0, 48, 0, 120, 48, 24) != 48)
            throw new AssertionError("Unmeasured viewport must retain the usual drag handle");
        if (KeyboardViewportSizing.floatingHandleHeightPx(700, 0, 40, 48, 100, 120, 48, 24) != 48)
            throw new AssertionError("Normal viewport must retain the usual drag handle");
        if (KeyboardViewportSizing.floatingHandleHeightPx(200, 0, 0, 48, 0, 120, 48, 24) != 32)
            throw new AssertionError("Short viewport should release only the space needed by keys");
        int handle = KeyboardViewportSizing.floatingHandleHeightPx(110, 0, 0, 48, 0, 120, 48, 24);
        if (handle != 24 || KeyboardViewportSizing.floatingKeysHeightPx(110, 0, 0, 48, handle, 0, 120, 300) != 38)
            throw new AssertionError("Extremely short viewport should retain the usable portion of the key area");
        if (KeyboardViewportSizing.floatingHandleHeightPx(180, 0, 0, 0, 0, 120, 48, 24) != 48)
            throw new AssertionError("Hidden toolbar should not force handle compression");
        checked += 5;
        // A host app floated into a short freeform window: the measured IME height is the only
        // trustworthy viewport signal, and a very short one must trade decoration for key area.
        KeyboardViewportSizing.Size windowed = KeyboardViewportSizing.resolve(
                1600, 1600, 1600, 2560, 2400, 30, 80, 60, 700, 2f);
        if (!windowed.compact || windowed.tiny)
            throw new AssertionError("Windowed host must be compact but not tiny: " + windowed.compact);
        if (windowed.keyboardHeightPx != 546)
            throw new AssertionError("Windowed host height must follow the measured viewport "
                    + windowed.keyboardHeightPx);
        checked++;
        KeyboardViewportSizing.Size tiny = KeyboardViewportSizing.resolve(
                1600, 1600, 1600, 2560, 2400, 30, 80, 60, 300, 2f);
        if (!tiny.compact || !tiny.tiny)
            throw new AssertionError("A 150dp viewport must be flagged tiny");
        if (tiny.keyboardHeightPx != 264 || tiny.bottomPaddingPx != 0 || tiny.sidePaddingPx != 48)
            throw new AssertionError("Tiny viewport padding/height: h=" + tiny.keyboardHeightPx
                    + " side=" + tiny.sidePaddingPx + " bottom=" + tiny.bottomPaddingPx);
        checked += 2;
        // Height-and-width both measured: the smaller cap wins.
        KeyboardViewportSizing.Size bothCaps = KeyboardViewportSizing.resolve(
                1600, 900, 1600, 2560, 2400, 30, 80, 60, 900, 2f);
        if (!bothCaps.compact || bothCaps.keyboardHeightPx != 702)
            throw new AssertionError("Measured width must still bound the height: " + bothCaps.keyboardHeightPx);
        checked++;
        // No measured height keeps the previous contract untouched.
        KeyboardViewportSizing.Size unmeasured = KeyboardViewportSizing.resolve(
                1600, 1600, 1600, 2560, 2400, 30, 80, 60, 0, 2f);
        if (unmeasured.compact || unmeasured.tiny || unmeasured.keyboardHeightPx != 768)
            throw new AssertionError("Unmeasured height must preserve the old sizing");
        checked++;
        if (KeyboardViewportSizing.dockedKeysHeightPx(380, 60, 110, 10, 30, 350) != 170 ||
            KeyboardViewportSizing.dockedKeysHeightPx(380, 0, 48, 10, 0, 192) != 192 ||
            KeyboardViewportSizing.dockedKeysHeightPx(0, 60, 110, 10, 30, 350) != 350 ||
            KeyboardViewportSizing.dockedKeysHeightPx(100, 60, 110, 10, 30, 350) != 1)
            throw new AssertionError("docked toolbar, drag strip and navigation must fit");
        checked += 4;
        if (KeyboardViewportSizing.toolColumns(600, 2f, 1f) != 4 ||
            KeyboardViewportSizing.toolColumns(600, 2f, 1.5f) != 2 ||
            KeyboardViewportSizing.toolColumns(350, 1f, 1.5f) != 3 ||
            KeyboardViewportSizing.toolColumns(120, 2f, 2f) != 1 ||
            KeyboardViewportSizing.toolColumns(1800, 2f, 2f) != 4)
            throw new AssertionError("responsive tool grid");
        checked += 5;
        // The tablet root shrinks or grows with preedit. Neither should move the key rows.
        for (int root : new int[]{0, 940, 905, 890, 863, 840, 905}) {
            int viewport = KeyboardViewportSizing.viewportHeightPx(true, root, 2272, 2400);
            check("wrapped tablet " + root, KeyboardViewportSizing.resolve(
                    1080, 1080, 1080, 2400, 2399, 30, 0, 0, viewport, 1.75f),
                    720, 0, 0, false);
        }
        if (KeyboardViewportSizing.viewportHeightPx(true, 840, 520, 2400) != 520 ||
            KeyboardViewportSizing.viewportHeightPx(true, 840, 0, 2400) != 2400 ||
            KeyboardViewportSizing.viewportHeightPx(false, 520, 0, 2400) != 520)
            throw new AssertionError("constrained and full-height input windows");
        checked += 3;
        System.out.println("PASS KeyboardViewportSizing: " + checked + " cases");
    }
}
