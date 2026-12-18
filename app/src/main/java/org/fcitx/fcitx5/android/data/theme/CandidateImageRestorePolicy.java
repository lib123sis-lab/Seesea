// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

/** A restored chooser can only resume while no later image action superseded it. */
public final class CandidateImageRestorePolicy {
    private CandidateImageRestorePolicy() {}
    public static boolean canRestore(String savedId, String activeId,
                                     boolean sameProcess, boolean generationCurrent) {
        return savedId != null && savedId.equals(activeId) && (!sameProcess || generationCurrent);
    }
}
