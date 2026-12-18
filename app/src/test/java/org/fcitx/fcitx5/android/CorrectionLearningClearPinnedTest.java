// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android;

import org.fcitx.fcitx5.android.data.learning.CorrectionLearning;
import org.junit.Test;
import java.util.Collections;
import java.util.Set;
import static org.junit.Assert.*;

/** Clearing learned statistics must never delete a mapping the user fixed. */
public class CorrectionLearningClearPinnedTest {
    private static final CorrectionLearning.Snapshot BASE = new CorrectionLearning.Snapshot("今天", 0, 2);
    private static final CorrectionLearning.Snapshot WRONG = new CorrectionLearning.Snapshot("今天在见", 0, 4);

    private static String hex64() {
        StringBuilder b = new StringBuilder();
        while (b.length() < 64) b.append("0123456789abcdef");
        return b.substring(0, 64);
    }

    private static String pinnedKey() {
        return "zaijian|在见|再见|" + hex64();
    }

    @Test public void clearKeepsPinnedRuleAndDropsTemporaryEvidence() {
        CorrectionLearning learning = new CorrectionLearning();
        String key = pinnedKey();
        assertTrue(learning.pin(key, 1000));
        learning.committed("zaijian", "在见", BASE, WRONG, 2000, Set.of());
        assertEquals(1, learning.recordCount());
        long before = learning.mutationVersion();

        learning.clear();

        assertTrue("pinned mapping must survive a learning reset", learning.pinned(key));
        assertEquals(Collections.singletonList(key), learning.pinnedKeys());
        assertEquals(0, learning.recordCount());
        assertEquals(0, learning.temporaryWeight("zaijian", "在见", 2100));
        assertTrue(learning.mutationVersion() > before);
    }

    @Test public void clearDropsRulesTheUserUnpinned() {
        CorrectionLearning learning = new CorrectionLearning();
        String key = pinnedKey();
        assertTrue(learning.pin(key, 1000));
        assertTrue(learning.unpin(key));
        assertFalse(learning.pinned(key));

        learning.clear();

        assertTrue(learning.pinnedKeys().isEmpty());
        assertFalse(learning.pinned(key));
        assertFalse("nothing left to unpin after a reset", learning.unpin(key));
    }
}
