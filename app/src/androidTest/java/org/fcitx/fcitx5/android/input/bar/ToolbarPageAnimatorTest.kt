/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.bar

import android.content.Context
import android.view.View
import android.view.animation.AlphaAnimation
import android.widget.FrameLayout
import android.widget.ViewAnimator
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolbarPageAnimatorTest {
    private class Page(context: Context, private val preferredWidth: Int) : View(context) {
        var measurements = 0
            private set

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            measurements++
            setMeasuredDimension(resolveSize(preferredWidth, widthMeasureSpec), resolveSize(48, heightMeasureSpec))
        }
    }

    @Test fun hiddenPagesAreMeasuredOnDemandWhenTheToolbarSizeIsFixed() {
        InstrumentationRegistry.getInstrumentation().let { instrumentation ->
            instrumentation.runOnMainSync {
                val context = instrumentation.targetContext
                val reference = ViewAnimator(context)
                val actual = ToolbarPageAnimator(context)
                val previous = addPages(reference)
                val next = addPages(actual)
                place(reference, 0)
                place(actual, 0)
                place(reference, 540)
                place(actual, 540)
                assertTrue(previous[1].measurements > 0)
                assertEquals(0, next[1].measurements)
                assertEquals(0, next[2].measurements)
                assertCurrentPageMatches(reference, actual)

                reference.displayedChild = 1
                actual.displayedChild = 1
                place(reference, 540)
                place(actual, 540)
                assertTrue(next[1].measurements > 0)
                assertCurrentPageMatches(reference, actual)
                assertEquals(0, next[2].measurements)

                place(reference, 230)
                place(actual, 230)
                assertCurrentPageMatches(reference, actual)
                assertEquals(0, next[2].measurements)
            }
        }
    }

    @Test fun adaptiveWidthAndExitAnimationKeepFrameworkMeasurement() {
        InstrumentationRegistry.getInstrumentation().let { instrumentation ->
            instrumentation.runOnMainSync {
                val context = instrumentation.targetContext
                val reference = ViewAnimator(context)
                val actual = ToolbarPageAnimator(context)
                addPages(reference)
                val next = addPages(actual)
                val width = View.MeasureSpec.makeMeasureSpec(540, View.MeasureSpec.AT_MOST)
                reference.measure(width, exact(144))
                actual.measure(width, exact(144))
                assertEquals(reference.measuredWidth, actual.measuredWidth)
                val previous = next[2].measurements
                assertTrue(previous > 0)

                for (animator in listOf(reference, actual)) {
                    animator.outAnimation = AlphaAnimation(1f, 0f).apply { duration = 200 }
                    animator.displayedChild = 1
                    place(animator, 230)
                }
                assertTrue(next[2].measurements > previous)
                assertCurrentPageMatches(reference, actual)
            }
        }
    }

    private fun addPages(animator: ViewAnimator) = listOf(48, 144, 280).map { preferred ->
        Page(animator.context, preferred).apply {
            animator.addView(this, FrameLayout.LayoutParams(-1, -1))
        }
    }

    private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)

    private fun place(animator: ViewAnimator, width: Int) {
        animator.measure(exact(width), exact(144))
        animator.layout(0, 0, width, 144)
    }

    private fun assertCurrentPageMatches(reference: ViewAnimator, actual: ViewAnimator) {
        fun geometry(view: View) = listOf(view.measuredWidth, view.measuredHeight, view.left, view.top, view.right, view.bottom)
        assertEquals(geometry(reference), geometry(actual))
        assertEquals(geometry(reference.currentView), geometry(actual.currentView))
    }
}
