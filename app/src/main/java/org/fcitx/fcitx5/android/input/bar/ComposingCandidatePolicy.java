// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.bar;

/**
 * Only real, active composition should occupy the candidate bar.
 * Native Pinyin engines can publish valid *next-word predictions* after
 * a commit while the editor preedit is empty; those are not live choices.
 */
public final class ComposingCandidatePolicy {
    private ComposingCandidatePolicy() {}
    public static boolean show(boolean preeditEmpty, boolean hasCandidates) {
        return !preeditEmpty && hasCandidates;
    }
}
