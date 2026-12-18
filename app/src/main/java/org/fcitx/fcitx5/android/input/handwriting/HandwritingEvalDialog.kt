// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import org.fcitx.fcitx5.android.R

/**
 * Debug-only evaluation capture page. It shows one target character at a time, records at most
 * three stroke samples per character and stores them as JSON under filesDir/handwriting-eval so
 * they can be pulled with adb and replayed by [HandwritingEvalTest].
 */
internal class HandwritingEvalDialog(context: Context) : Dialog(context) {
    private val characters = HandwritingEvalSet.all
    private val density = context.resources.displayMetrics.density
    private val progress = TextView(context)
    private val target = TextView(context)
    private val status = TextView(context)
    private val canvas = CaptureView(context)
    private val saveButton = MaterialButton(context)
    private val skipButton = MaterialButton(context)
    private val runButton = MaterialButton(context)
    private val collectButton = MaterialButton(context)
    private val captured = HashMap<Int, MutableSet<Int>>()
    private var index = 0
    private var attempt = 1

    init {
        window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
        )
        window?.setBackgroundDrawable(ColorDrawable(Color.WHITE))
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        root.addView(TextView(context).apply {
            text = context.getString(R.string.i18n_input_hw_eval_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        progress.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        root.addView(progress)
        root.addView(TextView(context).apply {
            text = context.getString(R.string.i18n_input_hw_eval_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(8), 0, dp(8))
        })
        val frame = FrameLayout(context)
        target.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 140f)
            alpha = 0.14f
            gravity = Gravity.CENTER
        }
        frame.addView(target, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        frame.addView(canvas, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        root.addView(status)
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val firstRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        firstRow.addView(MaterialButton(context).apply {
            text = context.getString(R.string.i18n_input_hw_eval_clear)
            setOnClickListener {
                canvas.clearInk()
                status.text = ""
            }
        })
        skipButton.text = context.getString(R.string.i18n_input_hw_eval_skip)
        skipButton.setOnClickListener { advance(false) }
        firstRow.addView(skipButton)
        collectButton.text = context.getString(R.string.i18n_input_hw_eval_collect)
        collectButton.setOnClickListener { startCollection() }
        firstRow.addView(collectButton)
        actions.addView(firstRow)
        val secondRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        saveButton.text = context.getString(R.string.i18n_input_hw_eval_save)
        saveButton.setOnClickListener { saveCurrent() }
        secondRow.addView(saveButton)
        runButton.text = context.getString(R.string.i18n_input_hw_eval_run)
        runButton.setOnClickListener { runEvaluation() }
        secondRow.addView(runButton)
        actions.addView(secondRow)
        root.addView(actions)
        setContentView(root)
        HandwritingEvalStore.attemptsIndex(context).forEach { (codePoint, attempts) ->
            captured[codePoint] = attempts.toMutableSet()
        }
        val unfinished = firstUnfinishedIndex()
        if (unfinished == null) {
            index = characters.lastIndex
            attempt = ATTEMPTS
            showDone()
        } else {
            index = unfinished
            attempt = ((captured[characters[index].codePointAt(0)]?.size ?: 0) + 1)
                .coerceAtMost(ATTEMPTS)
            updateProgress()
        }
    }

    private fun firstUnfinishedIndex(): Int? {
        characters.forEachIndexed { i, character ->
            if ((captured[character.codePointAt(0)]?.size ?: 0) < ATTEMPTS) return i
        }
        return null
    }

    private fun saveCurrent() {
        if (!canvas.hasInk()) {
            status.text = context.getString(R.string.i18n_input_hw_eval_empty)
            return
        }
        val character = characters[index]
        val sample = HandwritingEvalSample(
            char = character,
            codePoint = character.codePointAt(0),
            attempt = attempt,
            density = density,
            strokes = canvas.snapshot().map { stroke -> stroke.toList() },
            eventTimes = canvas.eventTimes(),
        )
        val file = runCatching { HandwritingEvalStore.save(context, sample) }.getOrNull()
        if (file != null) HandwritingEvalStore.saveBatch(context, sample)
        if (file == null) {
            status.text = context.getString(R.string.i18n_input_hw_eval_save_failed)
            return
        }
        captured.getOrPut(sample.codePoint) { mutableSetOf() }.add(attempt)
        status.text = context.getString(R.string.i18n_input_hw_eval_saved, file.name)
        advance(true)
    }

    /** Start a fresh 200-character pass; every saved attempt is also appended to samples-<date>.json. */
    private fun startCollection() {
        index = 0
        attempt = 1
        canvas.clearInk()
        status.text = context.getString(R.string.i18n_input_hw_eval_collect_started)
        saveButton.isEnabled = true
        skipButton.isEnabled = true
        runButton.isEnabled = true
        updateProgress()
    }

    private fun advance(saved: Boolean) {
        canvas.clearInk()
        if (saved && attempt < ATTEMPTS) attempt++ else {
            attempt = 1
            index++
        }
        if (index >= characters.size) {
            showDone()
            return
        }
        updateProgress()
    }

    /**
     * H1: replay every captured sample through the current engine and export a CSV baseline.
     * Runs one sample at a time so the recognition worker is never flooded.
     */
    private fun runEvaluation() {
        val app = context.applicationContext
        val samples = HandwritingEvalRunner.loadSamples(app)
        if (samples.isEmpty()) {
            status.text = context.getString(R.string.i18n_input_hw_eval_run_empty)
            return
        }
        OfflineRecognition.activate(app)
        runButton.isEnabled = false
        saveButton.isEnabled = false
        skipButton.isEnabled = false
        val total = samples.size
        var done = 0
        status.text = context.getString(R.string.i18n_input_hw_eval_run_progress, 0, total)
        val tracks = mutableListOf<List<String>>()
        val images = mutableListOf<List<String>>()
        HandwritingEvalRunner.evaluate(samples, { sample, onCandidates, onFailure ->
            val strokes = sample.strokes.map { it.toTypedArray() }
            OfflineRecognition.submitFused(strokes, true, {}, { fused ->
                status.post {
                    done++
                    status.text = context.getString(R.string.i18n_input_hw_eval_run_progress, done, total)
                }
                tracks.add(fused.track.map { it.text })
                images.add(fused.image?.candidates.orEmpty().map { it.text })
                onCandidates(HandwritingEvalRunner.candidateTexts(fused))
            }, { error ->
                tracks.add(emptyList())
                images.add(emptyList())
                onFailure(error)
            })
        }, { baseline ->
            val report = HandwritingEvalRunner.withModelScores(baseline, samples.map { it.char }, tracks, images)
            val file = HandwritingEvalRunner.writeReport(app, report)
            val summary = HandwritingEvalRunner.summary(report)
            status.text = buildString {
                append(summary)
                append('\n')
                append(file?.absolutePath ?: context.getString(R.string.i18n_input_hw_eval_run_failed))
            }
            runButton.isEnabled = true
            saveButton.isEnabled = true
            skipButton.isEnabled = true
        })
    }

    private fun showDone() {
        progress.text = context.getString(R.string.i18n_input_hw_eval_done)
        target.text = ""
        status.text = ""
        saveButton.isEnabled = false
        skipButton.isEnabled = false
        canvas.clearInk()
    }

    private fun updateProgress() {
        progress.text = context.getString(
            R.string.i18n_input_hw_eval_progress,
            index + 1,
            characters.size,
            attempt,
        )
        target.text = characters[index]
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    private class CaptureView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 3f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val strokes = mutableListOf<MutableList<FloatArray>>()
        private val times = mutableListOf<MutableList<Long>>()
        private var path: Path? = null

        fun hasInk(): Boolean = strokes.isNotEmpty()

        fun snapshot(): List<Array<FloatArray>> = strokes.map { it.toTypedArray() }

        fun eventTimes(): List<LongArray> = times.map { it.toLongArray() }

        fun clearInk() {
            strokes.clear()
            times.clear()
            path = null
            invalidate()
        }

        private fun begin(x: Float, y: Float, time: Long) {
            strokes += mutableListOf(floatArrayOf(x / density, y / density))
            times += mutableListOf(time)
            path = Path().apply { moveTo(x, y) }
            invalidate()
        }

        private fun extend(x: Float, y: Float, time: Long) {
            val stroke = strokes.lastOrNull() ?: return
            stroke += floatArrayOf(x / density, y / density)
            times.lastOrNull()?.add(time)
            path?.lineTo(x, y)
            invalidate()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> begin(event.x, event.y, event.eventTime)
                MotionEvent.ACTION_MOVE -> {
                    for (i in 0 until event.historySize) extend(event.getHistoricalX(i), event.getHistoricalY(i), event.getHistoricalEventTime(i))
                    extend(event.x, event.y, event.eventTime)
                }
                MotionEvent.ACTION_UP -> {
                    extend(event.x, event.y, event.eventTime)
                    path = null
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
                    if (times.isNotEmpty()) times.removeAt(times.lastIndex)
                    path = null
                    invalidate()
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            strokes.forEachIndexed { strokeIndex, stroke ->
                val current = Path()
                stroke.forEachIndexed { i, point ->
                    val x = point[0] * density
                    val y = point[1] * density
                    if (i == 0) current.moveTo(x, y) else current.lineTo(x, y)
                }
                if (stroke.isNotEmpty()) canvas.drawPath(current, paint)
                if (strokeIndex == strokes.lastIndex && stroke.size == 1) {
                    canvas.drawPoint(stroke[0][0] * density, stroke[0][1] * density, paint)
                }
            }
        }
    }

    private companion object {
        const val ATTEMPTS = 3
    }
}
