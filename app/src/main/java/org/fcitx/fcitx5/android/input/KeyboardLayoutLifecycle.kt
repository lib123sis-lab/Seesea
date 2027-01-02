// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input

/** Only a fully styled, attached pair of views from this generation can be reused. */
internal class KeyboardLayoutLifecycle {
    enum class Phase { IDLE, VIEW_READY, THEME_APPLIED }

    @Volatile var phase = Phase.IDLE
        private set
    private var revision = -1L

    private var localeTag: String? = null

    fun matchesLocale(tag: String) = localeTag == tag

    fun begin() {
        localeTag = null
        revision = -1L
        phase = Phase.VIEW_READY
    }

    fun applied(style: Long, tag: String) {
        if (phase != Phase.VIEW_READY) return
        localeTag = tag
        revision = style
        phase = Phase.THEME_APPLIED
    }

    fun canReuse(alive: Boolean, attached: Boolean, candidatesAttached: Boolean, style: Long, tag: String): Boolean {
        if (!alive) {
            revision = -1L
            localeTag = null
            phase = Phase.IDLE
            return false
        }
        return phase == Phase.THEME_APPLIED && revision == style && matchesLocale(tag) && attached && candidatesAttached
    }
}
