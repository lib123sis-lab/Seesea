/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.input.G61MeasureProbe

internal class KeyRow(context: Context, private val index: Int) : ConstraintLayout(context) {
    private var deferredMeasure = false
    private var useDirectLayout = false
    private var directMeasurementEnabled = true
    private var fractions = FloatArray(0)
    private var edges = IntArray(0)
    private var starts = IntArray(0)
    private var ends = IntArray(0)
    private var splitLayout = false
    var split = false
    var spaceIndex = -1

    private fun measureSplit(width: Int, heightSpec: Int): Boolean {
        if (childCount < 2 || width <= 0) return false
        if (starts.size != childCount) {
            starts = IntArray(childCount)
            ends = IntArray(childCount)
        }
        if (fractions.size != childCount) {
            fractions = FloatArray(childCount)
            edges = IntArray(childCount + 1)
        }
        for (i in 0 until childCount) {
            val key = getChildAt(i)
            fractions[i] = if (key.visibility == GONE) -1f
                else (key.layoutParams as LayoutParams).matchConstraintPercentWidth
        }
        val inset = (layoutParams as? MarginLayoutParams)?.marginStart?.coerceAtLeast(0) ?: 0
        if (!SplitRowGeometry.place(width, inset, resources.displayMetrics.density,
                fractions, spaceIndex, starts, ends)) return false
        for (i in 0 until childCount) {
            val key = getChildAt(i)
            if (key.visibility != GONE)
                key.measure(MeasureSpec.makeMeasureSpec(ends[i] - starts[i], MeasureSpec.EXACTLY), heightSpec)
        }
        setMeasuredDimension(width, MeasureSpec.getSize(heightSpec))
        return true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!BuildConfig.DEBUG || !G61MeasureProbe.active) {
            measureRow(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val wall = G61MeasureProbe.wall()
        val cpu = G61MeasureProbe.cpu()
        measureRow(widthMeasureSpec, heightMeasureSpec)
        G61MeasureProbe.rowEnd(
            index, widthMeasureSpec, heightMeasureSpec, measuredWidth, measuredHeight, wall, cpu
        )
    }

    private fun measureRow(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (widthMeasureSpec == MeasureSpec.EXACTLY &&
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY
        ) {
            deferredMeasure = true
            useDirectLayout = false
            setMeasuredDimension(0, MeasureSpec.getSize(heightMeasureSpec))
            return
        }
        val restoreConstraints = deferredMeasure || useDirectLayout || splitLayout
        deferredMeasure = false
        splitLayout = split && MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY &&
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY &&
            measureSplit(MeasureSpec.getSize(widthMeasureSpec), heightMeasureSpec)
        if (splitLayout) {
            useDirectLayout = false
            return
        }
        useDirectLayout = directMeasurementEnabled &&
            MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY &&
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY &&
            measurePackedRow(MeasureSpec.getSize(widthMeasureSpec), heightMeasureSpec)
        if (useDirectLayout) return
        if (restoreConstraints) {
            // A deferred or direct measure can leave the ConstraintLayout graph stale.
            forceLayout()
            for (i in 0 until childCount) getChildAt(i).forceLayout()
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun measurePackedRow(width: Int, heightMeasureSpec: Int): Boolean {
        if (MeasureSpec.getSize(heightMeasureSpec) <= 0 ||
            paddingLeft != 0 || paddingRight != 0 || paddingTop != 0 || paddingBottom != 0
        ) return false
        if (fractions.size != childCount) {
            fractions = FloatArray(childCount)
            edges = IntArray(childCount + 1)
        }
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child !is KeyView || child.visibility != View.VISIBLE) return false
            val p = child.layoutParams as LayoutParams
            if (p.width != 0 || p.height != 0 || p.dimensionRatio != null ||
                p.leftMargin != 0 || p.rightMargin != 0 || p.topMargin != 0 || p.bottomMargin != 0 ||
                p.matchConstraintMinWidth != 0 || p.matchConstraintMaxWidth != 0 ||
                p.matchConstraintMinHeight != 0 || p.matchConstraintMaxHeight != 0 ||
                p.matchConstraintDefaultHeight != LayoutParams.MATCH_CONSTRAINT_SPREAD ||
                p.horizontalWeight != -1f || p.horizontalBias != 0.5f ||
                p.startToStart != LayoutParams.UNSET || p.startToEnd != LayoutParams.UNSET ||
                p.endToStart != LayoutParams.UNSET || p.endToEnd != LayoutParams.UNSET ||
                p.topToTop != LayoutParams.PARENT_ID || p.bottomToBottom != LayoutParams.PARENT_ID ||
                (i == 0 && (p.leftToLeft != LayoutParams.PARENT_ID ||
                    p.horizontalChainStyle != LayoutParams.CHAIN_PACKED)) ||
                (i > 0 && p.leftToRight != getChildAt(i - 1).id) ||
                (i == childCount - 1 && p.rightToRight != LayoutParams.PARENT_ID) ||
                (i < childCount - 1 && p.rightToLeft != getChildAt(i + 1).id)
            ) return false
            fractions[i] = p.matchConstraintPercentWidth
        }
        if (!KeyRowEdges.calculate(width, fractions, edges)) return false
        for (i in 0 until childCount) {
            val keyWidth = edges[i + 1] - edges[i]
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(keyWidth, MeasureSpec.EXACTLY), heightMeasureSpec)
        }
        setMeasuredDimension(width, MeasureSpec.getSize(heightMeasureSpec))
        return true
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (deferredMeasure && left == right) return
        if (splitLayout) {
            for (i in 0 until childCount) getChildAt(i).layout(starts[i], 0, ends[i], bottom - top)
        } else if (useDirectLayout) {
            for (i in 0 until childCount) getChildAt(i).layout(edges[i], 0, edges[i + 1], bottom - top)
        } else {
            super.onLayout(changed, left, top, right, bottom)
        }
    }
}
