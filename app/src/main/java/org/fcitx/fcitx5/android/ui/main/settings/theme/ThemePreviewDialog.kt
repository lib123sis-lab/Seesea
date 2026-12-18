/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.theme.ThemeVideoImporter
import org.fcitx.fcitx5.android.ui.common.withLoadingDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import org.fcitx.fcitx5.android.design.MotionSpec
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.fragment.app.DialogFragment
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.CelestialBackdrop
import org.fcitx.fcitx5.android.data.theme.SceneryPhoto
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager

/**
 * Full-screen, throw-away preview of one theme.
 *
 * Keep edits local until the user taps Apply.
 */
class ThemePreviewDialog : DialogFragment() {

    companion object {
        private const val ARG_THEME = "theme"
        private const val ARG_LABEL = "label"
        private const val TAG = "ThemePreview"

        fun show(fragment: ThemeListFragment, theme: Theme, label: String? = null) {
            ThemePreviewDialog().apply {
                arguments = Bundle().apply {
                    putParcelable(ARG_THEME, theme)
                    putString(ARG_LABEL, label)
                }
            }.show(fragment.childFragmentManager, TAG)
        }
    }

    private lateinit var baseTheme: Theme
    private var displayLabel: String? = null

    private var styleDraft = KeycapStyle()

    private lateinit var previewUi: KeyboardPreviewUi
    private lateinit var previewHost: FrameLayout
    private lateinit var previewWrapper: FrameLayout

    private var previewPending = false
    private val renderDraft = Runnable {
        previewPending = false
        previewUi.previewKeycaps(styleDraft)
    }

    private val density get() = resources.displayMetrics.density

    private fun dp(value: Int) = (value * density).toInt()



    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, R.style.Theme_DialogTheme)
        baseTheme = savedInstanceState?.getParcelable<Theme>(ARG_THEME)
            ?: requireArguments().getParcelable(ARG_THEME) ?: run {
            dismissAllowingStateLoss()
            return
        }
        baseTheme = ThemeManager.characterPreview(baseTheme)
        // A personal theme's stored name is a stable id (usually a UUID), not a label. Carry the
        // gallery label across so the preview never shows that internal id to the user.
        displayLabel = requireArguments().getString(ARG_LABEL)
        styleDraft = savedInstanceState?.getIntArray("draft:${baseTheme.name}")?.let {
            KeycapStyle(it[0], it[1], it[2], it[3], it[4], it.getOrNull(5) ?: 0, it.getOrNull(6) == 1, it.getOrNull(7) == 1, it.getOrNull(8) == 1, it.getOrNull(9) == 1)
        } ?: KeycapStyle.read(requireContext(), baseTheme.name)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(ARG_THEME, baseTheme)
        with(styleDraft) {
            outState.putIntArray("draft:${baseTheme.name}", intArrayOf(blur, opacity, roundness, brightness, photoBlur, tone, if (celestialMotion) 1 else 0,
                if (sceneryPhoto) 1 else 0, if (waterMotion) 1 else 0, if (photoMotion) 1 else 0))
        }
    }



    private fun attrColor(attr: Int, fallback: Int = Color.GRAY): Int {
        val value = TypedValue()
        if (!requireContext().theme.resolveAttribute(attr, value, true)) return fallback
        return if (value.resourceId != 0) ContextCompat.getColor(requireContext(), value.resourceId)
        else value.data
    }

    private fun pill(bg: Int?, stroke: Int?, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radius).toFloat()
            if (bg != null) setColor(bg)
            if (stroke != null) setStroke(dp(1), stroke)
        }

    private fun text(
        content: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false
    ): TextView = TextView(requireContext()).apply {
        text = content
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    override fun onCreateView(
        inflater: android.view.LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        animateEntrance = savedInstanceState == null
        val ctx = requireContext()
        val surface = attrColor(com.google.android.material.R.attr.colorSurface, Color.DKGRAY)
        val onSurface = attrColor(com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        val onSurfaceVariant =
            attrColor(com.google.android.material.R.attr.colorOnSurfaceVariant, onSurface)
        val primary = ContextCompat.getColor(ctx, R.color.settings_accent)
        val onPrimary = ThemeContrast.readableOn(primary,
            attrColor(com.google.android.material.R.attr.colorOnPrimary, Color.BLACK))
        val outline = attrColor(com.google.android.material.R.attr.colorOutline, onSurfaceVariant)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(surface)
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
        }
        val title = text(displayLabel ?: ThemeLabels.of(ctx, baseTheme), 18f, onSurface, bold = true)
        header.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(header)

        val sideBySide = resources.configuration.run { screenHeightDp < 520 && screenWidthDp >= 520 }
        val content = LinearLayout(ctx).apply {
            orientation = if (sideBySide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        previewHost = FrameLayout(ctx).apply { setClipChildren(true) }
        previewUi = KeyboardPreviewUi(ctx, baseTheme)
        previewUi.previewKeycaps(styleDraft)
        previewWrapper = FrameLayout(ctx).also { wrapper ->
            wrapper.clipChildren = true
            wrapper.background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(surface)
            }
            wrapper.clipToOutline = true
            wrapper.addView(
                previewUi.root,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            previewHost.addView(
                wrapper,
                FrameLayout.LayoutParams(dp(320), dp(180)).apply { gravity = Gravity.CENTER }
            )
        }
        content.addView(previewHost, if (sideBySide) LinearLayout.LayoutParams(0, -1, 1f)
            else LinearLayout.LayoutParams(-1, 0, 1f))
        previewHost.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitPreview() }
        previewUi.onSizeMeasured = { _, _ -> fitPreview() }

        val controls = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }
        controls.addView(text(getString(R.string.theme_preview_hint), 13f, onSurfaceVariant).apply {
            setPadding(0, 0, 0, dp(8))
        })


        val binders = mutableListOf<() -> Unit>()
        refreshControls = { binders.forEach { it() } }
        if (SceneryPhoto.supported(baseTheme)) {
            val choices = com.google.android.material.button.MaterialButtonToggleGroup(ctx).apply {
                isSingleSelection = true
                isSelectionRequired = true
            }
            fun option(title: Int): Int {
                val button = com.google.android.material.button.MaterialButton(ctx, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    id = android.view.View.generateViewId()
                    setText(title)
                    minHeight = dp(48)
                }
                choices.addView(button, LinearLayout.LayoutParams(0, -2, 1f))
                return button.id
            }
            val solid = option(R.string.theme_deck_color)
            val photo = option(R.string.theme_deck_photo)
            controls.addView(choices, LinearLayout.LayoutParams(-1, -2))
            val water = if (SceneryPhoto.hasWater(baseTheme.name)) {
                com.google.android.material.materialswitch.MaterialSwitch(ctx).apply {
                    setText(R.string.theme_water_motion)
                    setTextColor(onSurface)
                    textSize = 15f
                    minHeight = dp(48)
                    setOnCheckedChangeListener { _, enabled ->
                        if (styleDraft.waterMotion != enabled) {
                            styleDraft = styleDraft.copy(waterMotion = enabled)
                            previewUi.previewKeycaps(styleDraft)
                        }
                    }
                    controls.addView(this, LinearLayout.LayoutParams(-1, -2))
                }
            } else null
            fun syncPhoto() {
                choices.check(if (styleDraft.sceneryPhoto) photo else solid)
                water?.visibility = if (styleDraft.sceneryPhoto) android.view.View.VISIBLE else android.view.View.GONE
                water?.isChecked = styleDraft.waterMotion
            }
            choices.addOnButtonCheckedListener { _, id, checked ->
                if (checked && styleDraft.sceneryPhoto != (id == photo)) {
                    styleDraft = styleDraft.copy(sceneryPhoto = id == photo)
                    syncPhoto()
                    previewUi.previewKeycaps(styleDraft)
                }
            }
            syncPhoto()
            binders.add { syncPhoto() }
        }
        if (CelestialBackdrop.isUniverse(baseTheme)) {
            val motion = com.google.android.material.materialswitch.MaterialSwitch(ctx).apply {
                setText(R.string.theme_celestial_motion)
                setTextColor(onSurface)
                textSize = 15f
                minHeight = dp(48)
                isChecked = styleDraft.celestialMotion
                setOnCheckedChangeListener { _, enabled ->
                    if (styleDraft.celestialMotion != enabled) {
                        styleDraft = styleDraft.copy(celestialMotion = enabled)
                        previewUi.previewKeycaps(styleDraft)
                    }
                }
            }
            controls.addView(motion, LinearLayout.LayoutParams(-1, -2))
            binders.add { motion.isChecked = styleDraft.celestialMotion }
        }
        (baseTheme as? Theme.Custom)?.takeIf { it.backgroundImage?.videoLoop == true }?.let { custom ->
            val video = VideoRangeControls(ctx) { start, end ->
                val updated = custom.copy(backgroundImage = custom.backgroundImage?.copy(
                    videoStartMs = start, videoEndMs = end))
                baseTheme = updated
                previewUi.previewVideo(updated, styleDraft)
            }
            video.sync(custom)
            controls.addView(video, -1, -2)
        }
        ThemeAdjustmentControls.bind(controls, baseTheme, onSurface, onSurfaceVariant, primary,
            binders, { styleDraft }, { styleDraft = it }) {
            if (!previewPending) {
                previewPending = true
                previewHost.postOnAnimation(renderDraft)
            }
        }

        val scrolling = android.widget.ScrollView(ctx).apply { addView(controls) }
        content.addView(scrolling, if (sideBySide) LinearLayout.LayoutParams(0, -1, 1f)
            else LinearLayout.LayoutParams(-1, 0, 1.25f))

        val buttons = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val cancel = text(getString(R.string.theme_preview_cancel), 15f, onSurface).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = pill(null, outline, 12)
            setOnClickListener { dismiss() }
        }
        val apply = text(getString(R.string.theme_preview_apply), 15f, onPrimary, bold = true).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = pill(primary, null, 12)
            setOnClickListener { applyTheme() }
        }
        buttons.addView(cancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        buttons.addView(apply, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(buttons)

        return root
    }


    private fun fitPreview() {
        if (!isAdded) return
        val hostWidth = previewHost.width
        val hostHeight = previewHost.height
        val intrinsicWidth = previewUi.intrinsicWidth
        val intrinsicHeight = previewUi.intrinsicHeight
        if (hostWidth <= 0 || hostHeight <= 0 || intrinsicWidth <= 0 || intrinsicHeight <= 0) return
        val scale = minOf(
            hostWidth.toFloat() / intrinsicWidth,
            hostHeight.toFloat() / intrinsicHeight
        )
        val scaledWidth = (intrinsicWidth * scale).toInt()
        val scaledHeight = (intrinsicHeight * scale).toInt()
        if (previewWrapper.layoutParams.width != scaledWidth ||
            previewWrapper.layoutParams.height != scaledHeight) {
            previewWrapper.layoutParams = FrameLayout.LayoutParams(scaledWidth, scaledHeight).apply {
                gravity = Gravity.CENTER
            }
        }
        previewWrapper.scaleX = 1f
        previewWrapper.scaleY = 1f
        if (previewUi.root.layoutParams.width != intrinsicWidth ||
            previewUi.root.layoutParams.height != intrinsicHeight) {
            previewUi.root.layoutParams = FrameLayout.LayoutParams(intrinsicWidth, intrinsicHeight)
        }
        previewUi.root.scaleX = scale
        previewUi.root.scaleY = scale
        previewUi.root.pivotX = 0f
        previewUi.root.pivotY = 0f
    }



    private var refreshControls: (() -> Unit)? = null
    private val drafts = mutableMapOf<String, KeycapStyle>()
    private val appearanceListener = ThemeManager.OnThemeChangeListener {
        view?.post { syncCharacterPreview() }
    }

    private fun syncCharacterPreview() {
        if (view == null || !this::previewUi.isInitialized) return
        val next = ThemeManager.characterPreview(baseTheme)
        if (next.name == baseTheme.name) return
        drafts[baseTheme.name] = styleDraft
        baseTheme = next
        styleDraft = drafts[next.name] ?: KeycapStyle.read(requireContext(), next.name)
        previewUi.onSizeMeasured = null
        previewWrapper.removeView(previewUi.root)
        previewUi = KeyboardPreviewUi(requireContext(), next)
        previewUi.onSizeMeasured = { _, _ -> fitPreview() }
        previewUi.previewKeycaps(styleDraft)
        previewWrapper.addView(previewUi.root, FrameLayout.LayoutParams(-1, -1))
        refreshControls?.invoke()
        fitPreview()
    }

    override fun onDestroyView() {
        ThemeManager.removeOnChangedListener(appearanceListener)
        refreshControls = null
        if (this::previewHost.isInitialized) {
            previewHost.animate().cancel()
            previewHost.removeCallbacks(renderDraft)
            previewPending = false
            previewUi.onSizeMeasured = null
        }
        super.onDestroyView()
    }

    private var applyingVideo = false

    private fun applyTheme() {
        if (applyingVideo) return
        val theme = baseTheme
        if (theme is Theme.Custom && theme.backgroundImage?.videoLoop == true &&
            ThemeManager.getTheme(theme.name) != theme) {
            applyingVideo = true
            val background = theme.backgroundImage
            val width = previewUi.intrinsicWidth
            val height = previewUi.intrinsicHeight
            viewLifecycleOwner.lifecycleScope.withLoadingDialog(requireContext()) {
                try {
                    if (android.os.Build.VERSION.SDK_INT >= 28 && background != null) {
                        withContext(Dispatchers.IO) {
                            ThemeVideoImporter.refreshPoster(background, width, height)
                        }
                    }
                    if (!isAdded || dialog?.isShowing != true) return@withLoadingDialog
                    ThemeManager.saveTheme(theme)
                    finishApply(theme)
                } finally {
                    applyingVideo = false
                }
            }
        } else finishApply(theme)
    }

    private fun finishApply(theme: Theme) {
        val changed = styleDraft != KeycapStyle.read(requireContext(), theme.name)
        if (changed) styleDraft.save(requireContext(), theme.name)
        (parentFragment as? ThemeListFragment)?.applyTheme(theme)
        if (changed) ThemeManager.refreshAppearanceFont()
        dismissAllowingStateLoss()
    }

    private val entrance = org.fcitx.fcitx5.android.ui.main.settings.SettingsEntrance()

    override fun onDismiss(dialog: android.content.DialogInterface) {
        entrance.finish()
        super.onDismiss(dialog)
    }

    override fun onStop() {
        entrance.finish()
        super.onStop()
    }

    private var animateEntrance = true

    override fun onStart() {
        dialog?.window?.apply {
            setWindowAnimations(if (MotionSpec.reduceMotion(decorView.context)) 0 else R.style.ThemeEditorMotion)
        }
        super.onStart()
        if (this::baseTheme.isInitialized && ThemeManager.isCharacter(baseTheme)) {
            ThemeManager.addOnChangedListener(appearanceListener)
            syncCharacterPreview()
        }
        dialog?.window?.apply {
            // Keep the surface opaque. A second fade on the window exposes the gallery
            // underneath and restarts from a different offset on a quick back gesture.
            entrance.start(requireView(), animateEntrance)
            animateEntrance = false
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(GradientDrawable().apply {
                setColor(attrColor(com.google.android.material.R.attr.colorSurface, Color.DKGRAY))
            })
        }
    }
}
