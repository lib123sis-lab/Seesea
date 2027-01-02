// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

/** String.codePoints().toArray() for Android 6, including unpaired surrogates. */
public final class InkCodePoints {
    private InkCodePoints() { }

    /** CJK unified and compatibility blocks, without relying on the phone's Unicode version. */
    public static boolean isHan(int cp) {
        return cp==0x3007 || cp>=0x3400 && cp<=0x4dbf || cp>=0x4e00 && cp<=0x9fff ||
                cp>=0xf900 && cp<=0xfa6d || cp>=0xfa70 && cp<=0xfad9 ||
                cp>=0x20000 && cp<=0x2a6df || cp>=0x2a700 && cp<=0x2ee5f ||
                cp>=0x2f800 && cp<=0x2fa1d || cp>=0x30000 && cp<=0x3347f;
    }

    static int[] of(String text) {
        int[] result = new int[text.codePointCount(0, text.length())];
        for (int i = 0, offset = 0; i < result.length; i++) {
            int cp = text.codePointAt(offset);
            result[i] = cp;
            offset += Character.charCount(cp);
        }
        return result;
    }
}
