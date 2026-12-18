// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton

/** One entry point instead of another permanent row of action buttons. */
object DictionaryBulkDialog {
    internal fun resourceActionsContent(context: android.content.Context, summary: String, actions: List<String>): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (24 * context.resources.displayMetrics.density).toInt()
            setPadding(inset, 0, inset, inset)
            addView(TextView(context).apply {
                text = summary
                val bottom = (12 * context.resources.displayMetrics.density).toInt()
                setPadding(0, 0, 0, bottom)
            })
            actions.forEach { label ->
                addView(MaterialButton(context).apply {
                    text = label
                    isAllCaps = false
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
        }
}
