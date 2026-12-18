// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

/** Output allowlist only: each retained character still requires real model CTC evidence. */
final class RecognitionAlphabet {
    private RecognitionAlphabet() {}
    static boolean chinese(int cp) {
        return cp >= 0x3400 && cp <= 0x9fff || cp >= 0x20000 && cp <= 0x323af
            || cp >= '0' && cp <= '9'
            || "，。！？、；：‘’“”（）《》〈〉【】〔〕［］｛｝—…·×÷√±≤≥≠∞％＋－＝".indexOf(cp) >= 0
            || cp >= 33 && cp <= 126 && !Character.isLetterOrDigit(cp);
    }
}
