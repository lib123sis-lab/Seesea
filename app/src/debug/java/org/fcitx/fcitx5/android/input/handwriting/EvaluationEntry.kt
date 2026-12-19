// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.view.View

internal fun evaluationListener(): View.OnLongClickListener? = View.OnLongClickListener { view ->
    HandwritingEvalDialog(view.context).show()
    true
}
