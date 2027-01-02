/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar

import android.content.Context
import android.content.SharedPreferences
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.view.View
import android.widget.FrameLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.theme.*
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent

/** Keeps the independent photo, contrast layer and system blur in sync with keyboard glass. */
internal class BarBackdrop(
    private val context: Context,
    private val service: FcitxInputMethodService,
    private val theme: Theme,
    private val root: () -> View,
) {
    private val view get() = root()
    private val backgroundImage by lazy { CandidateBarBackgroundView(context, clippedByParent = true) }
    private fun layer() = View(context).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    val glassSurface by lazy { layer() }
    private val contrastLayer by lazy { layer() }
    private var backgroundRevision: String? = null
    private var skinArt: String? = null
    private var backgroundLoad: Job? = null
    private var customBackgroundPresent = false
    private var systemBlurPresent = false
    private val change = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "revision" || key == null) refreshCustomBackground()
    }

    fun updateGlassAlpha(palette: Theme = theme) {
        val unified = ThemeManager.glassActive
        // Let the continuous keyboard backdrop paint the entire strip in glass mode.
        // Keep the user's independent background for switching back to flat mode.
        val layerVisibility = if (unified) View.GONE else View.VISIBLE
        backgroundImage.visibility = layerVisibility
        // GlassSurface leaves the base transparent in glass mode. Keep skin artwork
        // over that shared backdrop without adding a second opaque panel.
        glassSurface.visibility = if (glassSurface.foreground != null) View.VISIBLE else layerVisibility
        contrastLayer.visibility = layerVisibility
        if (unified) {
            glassSurface.alpha = 1f
            return
        }
        val alpha = if (systemBlurPresent) .55f else if (customBackgroundPresent) .7f else 1f
        glassSurface.alpha = alpha
        contrastLayer.setBackgroundColor(palette.barWash(alpha))
    }
    val systemBackdrop: BackdropController? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            SystemCandidateBlurController(service, view.parent as? View ?: view) { active ->
                systemBlurPresent = active
                updateGlassAlpha()
            }
        else null
    }

    fun install(frame: FrameLayout) {
        with(frame) {
            add(backgroundImage, lParams(matchParent, matchParent))
            add(glassSurface, lParams(matchParent, matchParent))
            add(contrastLayer, lParams(matchParent, matchParent))
            theme.bind(contrastLayer) { _, palette ->
                updateGlassAlpha(palette)
                refreshCustomBackground()
            }
            val preferences = CandidateBarBackgroundStore.preferences(context)
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    preferences.registerOnSharedPreferenceChangeListener(change)
                    refreshCustomBackground()
                }
                override fun onViewDetachedFromWindow(v: View) {
                    preferences.unregisterOnSharedPreferenceChangeListener(change)
                }
            })
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> systemBackdrop?.refresh() }
        }
    }

    fun startInput() {
        updateGlassAlpha()
        refreshCustomBackground()
        systemBackdrop?.start()
    }

    private fun refreshCustomBackground() {
        val art = theme.importedLayout()?.bar
        if (ThemeManager.glassActive && art == null && skinArt == null) return
        val revision = CandidateBarBackgroundStore.revision(context)
        backgroundImage.refreshBlur()
        if (backgroundRevision == revision && (customBackgroundPresent || skinArt == art)) return
        backgroundRevision = revision
        skinArt = art
        backgroundLoad?.cancel()
        // Remove the old skin immediately. A transparent PNG uses the live bar colour underneath.
        glassSurface.foreground = null
        customBackgroundPresent = false
        backgroundImage.setImageBitmap(null)
        updateGlassAlpha()
        backgroundLoad = service.lifecycleScope.launch {
            val (image, skin) = withContext(Dispatchers.IO) {
                val photo = CandidateBarBackgroundStore.read(context)
                photo to if (photo == null && art != null) SkinBitmaps.decode(art) else null
            }
            if (CandidateBarBackgroundStore.revision(context) != revision) return@launch
            backgroundImage.setImageBitmap(image)
            glassSurface.foreground = skin?.let { BitmapDrawable(context.resources, it) }
            customBackgroundPresent = image != null
            updateGlassAlpha()
            backgroundImage.refreshBlur()
        }
    }
}
