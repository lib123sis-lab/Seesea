// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

/** Serializes only the final rename/delete, never bitmap decoding or compression. */
public final class CandidateImageOperationGate {
    private long generation;

    public synchronized long begin() { return ++generation; }
    public synchronized boolean isCurrent(long operation) { return operation == generation; }
    public synchronized boolean commitIfCurrent(long operation, Runnable commit) {
        if (operation != generation) return false;
        commit.run();
        return true;
    }
}
