// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice;

/** Native candidate snapshots: delayed taps cannot select an index from a newer composition. */
public final class VoicePinyinCandidates {
    private long revision;
    private String[] candidates = new String[0];
    public synchronized long update(boolean preeditEmpty, String[] values) {
        candidates = preeditEmpty ? new String[0] : values.clone();
        return ++revision;
    }
    public synchronized void clear() { candidates = new String[0]; ++revision; }
    public synchronized boolean isCurrent(long token) { return token == revision && candidates.length > 0; }
    public synchronized boolean append(long token, int offset, String[] values) {
        if (!isCurrent(token) || offset != candidates.length) return false;
        String[] joined = java.util.Arrays.copyOf(candidates, offset + values.length);
        System.arraycopy(values, 0, joined, offset, values.length);
        candidates = joined;
        return true;
    }
    public synchronized boolean accepts(long token, int index, String value) {
        return token == revision && index >= 0 && index < candidates.length && candidates[index].equals(value);
    }
}
