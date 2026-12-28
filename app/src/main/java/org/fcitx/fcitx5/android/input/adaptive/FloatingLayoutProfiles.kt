// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.adaptive

/** Codec for atomic SharedPreferences snapshots. The caller supplies a known window mode;
 * an IME must not infer the host application's window mode from screen dimensions. */
internal object FloatingLayoutProfiles {
    const val PREFS = "tablet-ime-layout"
    const val MIN_WIDTH_DP = 220
    const val MIN_HEIGHT_DP = 120

    // A 280dp floor left a 320dp phone with no inward travel at its default width.
    // Retain the tablet floor and shrink only as the usable window narrows.
    fun minimumWidthPx(viewport: Int, dp: (Int) -> Int): Int =
        (viewport / 2).coerceIn(dp(MIN_WIDTH_DP), dp(280)).coerceAtMost(viewport.coerceAtLeast(1))
    enum class Mode { FLOATING, FLOATING_WINDOWED }
    enum class Orientation { PORTRAIT, LANDSCAPE, UNDEFINED }
    data class Scope(val mode: Mode, val orientation: Orientation)
    data class Snapshot(val x: Float = .5f, val y: Float = 1f, val widthDp: Int = 0, val keysHeightDp: Int = 0)

    /** A temporarily constrained host can reduce the rendered size but may never
     * replace dimensions that the user already chose in this orientation. */
    fun lockMeasuredSize(saved: Snapshot, widthDp: Int, keysDp: Int): Snapshot {
        if (widthDp < MIN_WIDTH_DP || keysDp < MIN_HEIGHT_DP) return saved
        return saved.copy(
            widthDp = saved.widthDp.takeIf { it > 0 } ?: widthDp,
            keysHeightDp = saved.keysHeightDp.takeIf { it > 0 } ?: keysDp
        )
    }

    fun prefix(scope: Scope): String = "profile-v1/${scope.mode.name.lowercase()}/${scope.orientation.name.lowercase()}/"
    fun handPrefix(orientation: Orientation) = "one-hand-v1/${orientation.name}/"

    /** Read-only fallback preserves old users' unscoped settings until this scope is saved. */
    fun load(values: Map<String, *>, scope: Scope): Snapshot {
        val scoped = prefix(scope)
        val root = if (values[scoped + "present"] == true) scoped else ""
        fun fraction(key: String, fallback: Float): Float {
            val number = (values[root + key] as? Number)?.toFloat() ?: return fallback
            return if (number.isFinite()) number.coerceIn(0f, 1f) else fallback
        }
        fun dimension(key: String): Int = ((values[root + key] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
        return Snapshot(fraction("position-x", .5f), fraction("position-y", 1f),
            dimension("width-dp"), dimension("keys-height-dp"))
    }

    /** Commit all values together so partial drags cannot mix with a different scope. */
    fun updates(scope: Scope, state: Snapshot): Map<String, Any> {
        val root = prefix(scope)
        fun fraction(value: Float, fallback: Float) = if (value.isFinite()) value.coerceIn(0f, 1f) else fallback
        return mapOf(root + "present" to true, root + "position-x" to fraction(state.x, .5f),
            root + "position-y" to fraction(state.y, 1f), root + "width-dp" to state.widthDp.coerceAtLeast(0),
            root + "keys-height-dp" to state.keysHeightDp.coerceAtLeast(0))
    }
}
