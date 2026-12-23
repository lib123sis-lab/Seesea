// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.*;

/** Two NCNN predictions and a shared immutable alphabet. Retains no native handle or ink. */
public final class CommonGlyphs {
    private final Set<String> alphabet;
    private final String first, second;

    private final int margin;

    CommonGlyphs(Set<String> alphabet, String first, String second) {
        this(alphabet, first, second, Integer.MAX_VALUE);
    }

    CommonGlyphs(Set<String> alphabet, String first, String second, int margin) {
        this.margin = margin;
        this.alphabet = alphabet;
        this.first = first;
        this.second = second;
    }

    /** Never replace a phrase, symbol, or extension slot. Keep displaced words scrollable. */
    public List<String> merge(List<String> base) {
        if (base.isEmpty() || !alphabet.contains(base.get(0))) return base;
        LinkedHashSet<String> common = new LinkedHashSet<>();
        // Only defer to the previous winner when NCNN also ranks it second.
        // A logit gap below ln(2) gives less than 2:1 evidence for swapping.
        String leader = base.get(0);
        if (second.equals(leader) && margin < 693) common.add(leader);
        common.add(first);
        common.add(base.get(0));
        common.add(second);
        for (String word : base) if (alphabet.contains(word)) common.add(word);
        Iterator<String> next = common.iterator();
        ArrayList<String> result = new ArrayList<>(base.size() + 2);
        for (String word : base) {
            if (!alphabet.contains(word)) result.add(word);
            else if (next.hasNext()) result.add(next.next());
        }
        while (next.hasNext()) result.add(next.next());
        return result;
    }
}
