// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme

/**
 * A short, ordered list of poses that reads as one gesture.
 *
 * The atlas still holds a single still per pose, so a "continuous" action is built by holding a
 * couple of existing poses in sequence rather than by inventing artwork. Keeping the plan here in
 * plain strings lets the JVM tests check the timings without loading a View.
 */
object CharacterMotionPolicy {
    data class Step(val pose: String, val holdMs: Long)

    const val SUCCESS = "WAVE"
    const val FAILURE = "BLINK"

    fun sequence(feedback: String, sleeping: Boolean): List<Step> = when {
        sleeping -> listOf(Step("Blink", 650L))
        feedback == SUCCESS -> listOf(Step("Waving", 450L), Step("Standing", 170L), Step("Waving", 450L))
        feedback == FAILURE -> listOf(Step("Blink", 360L), Step("Standing", 150L), Step("Blink", 360L))
        feedback == "TYPE" -> listOf(Step("Typing", 650L))
        feedback == "WRITE" -> listOf(Step("Writing", 650L))
        feedback == "HEADPHONES" -> listOf(Step("Headphones", 650L))
        else -> listOf(Step("Standing", 400L))
    }

    /** One full breath in milliseconds; slow enough to read as breathing, not as a jitter. */
    const val BREATH_PERIOD_MS = 2400.0

    /**
     * A held pose is a single still in the atlas. Scaling it by ±[amplitude] around the centre is
     * what makes a 650 ms hold look alive instead of frozen while a gesture plays.
     */
    fun breathScale(elapsedMs: Long, amplitude: Double = 0.012): Float {
        val phase = (elapsedMs % BREATH_PERIOD_MS.toLong()) / BREATH_PERIOD_MS * 2.0 * Math.PI
        return (1.0 + amplitude * Math.sin(phase)).toFloat()
    }

    /** Success and failure must never look identical. */
    fun distinct(feedback: String): Boolean =
        sequence(feedback, sleeping = false) != sequence(FAILURE, sleeping = false) || feedback == FAILURE
}
