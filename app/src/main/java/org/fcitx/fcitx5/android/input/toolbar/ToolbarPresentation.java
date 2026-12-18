/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.toolbar;
/** Presentation only. This policy has no reference to the input engine or editor. */
public final class ToolbarPresentation {
    private boolean preedit, candidates, composing;
    private Boolean toolbar;
    public void reset() { preedit = candidates = composing = false; toolbar = null; }
    public void showToolbar() { toolbar = true; }
    public void showCandidates() { toolbar = false; }
    public boolean wantsToolbar() { return Boolean.TRUE.equals(toolbar); }
    public void automatic() { toolbar = null; }
    public boolean hasComposition() { return composing; }
    public void preedit(boolean present, boolean autoAfterCommit) { preedit = present; update(autoAfterCommit); }
    public void candidates(boolean present, boolean autoAfterCommit) { candidates = present; update(autoAfterCommit); }
    private void update(boolean autoAfterCommit) {
        boolean next = preedit || candidates;
        if (!composing && next) toolbar = null; // A fresh composition starts with candidates.
        if (composing && !next) toolbar = autoAfterCommit ? true : (toolbar == null ? false : toolbar);
        composing = next;
    }
    public boolean toolbar(boolean automaticToolbar) { return toolbar == null ? automaticToolbar : toolbar; }
}
