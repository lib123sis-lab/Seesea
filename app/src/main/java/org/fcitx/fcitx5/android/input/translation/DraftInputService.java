// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation;

import android.inputmethodservice.InputMethodService;
import android.view.inputmethod.InputConnection;

/** All existing keyboard modes share this route, including voice, handwriting and backspace. */
public abstract class DraftInputService extends InputMethodService {
    private volatile InputConnection draft;
    protected final void routeDraft(InputConnection connection) { draft = connection; }
    protected final InputConnection hostConnection() { return super.getCurrentInputConnection(); }
    @Override public InputConnection getCurrentInputConnection() {
        InputConnection current = draft;
        return current != null ? current : hostConnection();
    }
}
