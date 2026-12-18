// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.common;

/** Main-thread lifecycle token for callbacks that can remain queued after removal. */
final class DialogBlurListenerEpoch {
    private long generation;
    private boolean attached;

    long attach() { attached = true; return ++generation; }
    void detach() { attached = false; ++generation; }
    boolean isAttached() { return attached; }
    boolean isCurrent(long token) { return attached && token == generation; }
}
