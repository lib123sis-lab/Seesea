// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import java.nio.FloatBuffer
import kotlin.math.*

/** Geometry in detector coordinates. A projection along the principal axis allows
 * one deskewed recognition pass per line, including text along a slanted sign. */
internal object PhotoText {
    data class Line(val cx: Float, val cy: Float, val width: Float, val height: Float, val degrees: Float)
    data class Read(val line: Line, val text: String)

    /** Pair neighboring labels, not addresses or prose. A common baseline is
     * already handled by the detector. Never join two separate columns. */
    fun groupSize(reads: List<Read>, start: Int): Int {
        fun shortLabel(s: String) = s.length in 1..40 && s.any(Char::isLetter) &&
            s.all { it.isLetter() || it == ' ' || it == '-' || it == '\'' || it == '’' }
        val first = reads[start]
        if (!shortLabel(first.text)) return 1
        var count = 1
        while (count < 4 && start + count < reads.size) {
            val next = reads[start + count]
            val a = reads[start + count - 1].line
            val b = next.line
            val shorter = min(a.height, b.height)
            val taller = max(a.height, b.height)
            val dx = abs(a.cx - b.cx)
            val left = abs((a.cx - a.width / 2) - (b.cx - b.width / 2))
            if (!shortLabel(next.text) || shorter < taller * .6f ||
                b.cy - a.cy !in shorter * .6f..taller * 4f ||
                abs(b.degrees - a.degrees) > 12f || min(dx,left) > shorter * .8f) break
            count++
        }
        return count
    }

    fun splitLabels(output: String, count: Int): List<String>? {
        if ('\n' in output || '\r' in output) return null
        return output.split('/', '／').map { it.trim() }
            .takeIf { it.size == count && it.none(String::isBlank) }
    }

    fun regions(map: FloatArray, w: Int, h: Int): List<Line> {
        require(w > 0 && h > 0 && map.size == w * h)
        val points = IntArray(map.size)
        val lines = ArrayList<Line>()
        for (i in map.indices) {
            if (map[i] < .3f || !map[i].isFinite()) continue
            var count = 1
            var cursor = 0
            points[0] = i
            var score = map[i].toDouble()
            map[i] = 0f
            var sx = 0.0
            var sy = 0.0
            var xx = 0.0
            var yy = 0.0
            var xy = 0.0
            while (cursor < count) {
                val p = points[cursor++]
                val x = p % w
                val y = p / w
                sx += x
                sy += y
                xx += x * x
                yy += y * y
                xy += x * y
                for (v in max(0,y-1)..min(h-1,y+1)) for (u in max(0,x-1)..min(w-1,x+1)) {
                    val q = v * w + u
                    if (map[q] >= .3f) {
                        points[count++] = q
                        score += map[q]
                        map[q] = 0f
                    }
                }
            }
            if (count < 20 || score / count < .60) continue
            val a = xx - sx * sx / count
            val b = yy - sy * sy / count
            val angle = if (a > 1.6 * b) .5 * atan2(2 * (xy - sx * sy / count), a - b) else 0.0
            val cos = cos(angle)
            val sin = sin(angle)
            var left = Double.POSITIVE_INFINITY
            var right = Double.NEGATIVE_INFINITY
            var top = left
            var bottom = right
            for (k in 0 until count) {
                val x = points[k] % w
                val y = points[k] / w
                val u = x * cos + y * sin
                val v = y * cos - x * sin
                left = min(left, u)
                right = max(right, u)
                top = min(top, v)
                bottom = max(bottom, v)
            }
            val width = right - left + 1
            val height = bottom - top + 1
            if (min(width,height) < 3 || width < height * .32) continue
            val grow = 1.5 * width * height / (width + height)
            val u = (left + right + 1) * .5
            val v = (top + bottom + 1) * .5
            lines += Line((u*cos-v*sin).toFloat(), (u*sin+v*cos).toFloat(),
                (width + grow).toFloat(), (height + grow).toFloat(), Math.toDegrees(angle).toFloat())
        }
        return joinNeighbors(lines)
    }

    // Detection may produce one box per glyph or per word. Join only neighbors
    // with compatible baselines and cap heights. Leave columns and stacked lines alone.
    private fun joinNeighbors(lines: List<Line>): List<Line> {
        val rows = mutableListOf<Line>()
        for (next in lines.sortedBy { it.cx - it.width / 2 }) {
            val start = next.cx - next.width / 2
            val index = rows.indexOfLast { row ->
                val small = min(row.height, next.height)
                val gap = start - row.cx - row.width / 2
                abs(next.cy - row.cy) < small * .32f &&
                    small >= .6f * max(row.height, next.height) &&
                    gap in -small * .37f..small * .55f &&
                    abs(row.degrees) < 8f && abs(next.degrees) < 8f
            }
            if (index == -1) {
                rows += next
            } else {
                val row = rows[index]
                val left = row.cx - row.width / 2
                val right = next.cx + next.width / 2
                val top = min(row.cy - row.height / 2, next.cy - next.height / 2)
                val bottom = max(row.cy + row.height / 2, next.cy + next.height / 2)
                rows[index] = Line((left + right) / 2, (top + bottom) / 2, right - left, bottom - top, 0f)
            }
        }
        return rows.sortedWith(compareBy({ it.cy }, { it.cx }))
    }

    /** Very large letters can be detected as separate radicals or partial lines.
     * Only adopt a second scale that covers the original significant detections. */
    fun forLargePrint(lines: List<Line>, shortSide: Int, retry: () -> List<Line>): List<Line> {
        if (lines.isEmpty()) return retry()
        if (lines.size > 8 || lines.maxOf { it.height } < shortSide * .13f) return lines
        val coarse = retry()
        if (coarse.isEmpty() || coarse.size > lines.size) return lines
        // A coarse box must not collapse two complete rows into one OCR strip.
        for (block in coarse) {
            val rows = lines.filter { row ->
                row.width >= row.height * 2.5f &&
                    abs(row.cx - block.cx) <= block.width * .55f &&
                    abs(row.cy - block.cy) <= block.height * .55f
            }
            if (rows.any { a -> rows.any { b ->
                b.cy - a.cy >= (a.height + b.height) / 2 &&
                    abs(a.cx - b.cx) < (a.width + b.width) / 2
            } }) return lines
        }
        val allCovered = lines.all { a ->
            coarse.any { b ->
                abs(a.cx - b.cx) <= b.width * .55f && abs(a.cy - b.cy) <= b.height * .55f
            }
        }
        val moreComplete = coarse.sumOf { (it.width * it.height).toDouble() } >
            lines.sumOf { (it.width * it.height).toDouble() } * 1.24
        return if (allCovered && moreComplete) coarse else lines
    }

    fun decode(data: FloatBuffer, alphabet: List<String>): String? {
        require(alphabet.size > 1 && data.remaining() % alphabet.size == 0)
        val text = StringBuilder()
        var sum = 0f
        var count = 0
        var previous = 0
        while (data.hasRemaining()) {
            var best = 0
            var score = data.get()
            for (k in 1 until alphabet.size) {
                val value = data.get()
                if (value > score) {
                    best = k
                    score = value
                }
            }
            if (best != 0 && previous != best) {
                text.append(alphabet[best])
                sum += score
                count++
            }
            previous = best
        }
        return text.toString().trim().takeIf { it.isNotEmpty() && count > 0 && sum / count >= .58f }
    }
}

