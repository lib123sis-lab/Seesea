// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.common;

import org.junit.Test;
import static org.junit.Assert.*;

public class DialogBlurListenerEpochTest {
    @Test public void queuedOldCallbackIsRejectedAfterReattach() {
        DialogBlurListenerEpoch epochs = new DialogBlurListenerEpoch();
        long first = epochs.attach();
        assertTrue(epochs.isCurrent(first));
        epochs.detach();
        assertFalse(epochs.isCurrent(first));
        long second = epochs.attach();
        assertTrue(epochs.isCurrent(second));
        assertFalse(epochs.isCurrent(first));
        epochs.detach();
        assertFalse(epochs.isCurrent(second));
    }
}
