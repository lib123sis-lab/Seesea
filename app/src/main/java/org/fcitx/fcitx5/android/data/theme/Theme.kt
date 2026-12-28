/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Parcelable
import android.util.LruCache
import android.view.Gravity
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.Serializable
import org.fcitx.fcitx5.android.utils.DarkenColorFilter
import org.fcitx.fcitx5.android.utils.RectSerializer
import org.fcitx.fcitx5.android.utils.alpha
import org.fcitx.fcitx5.android.utils.appContext
import timber.log.Timber
import java.io.File

/**
 * Keycap depth shared by every theme that sits on a coloured/photo backdrop: the character presets
 * (南看海), the photo-backed scenery/landmark presets, and user-created custom
 * themes. Only the alpha channel changes: a pale palette stays pale, a dark one stays dark, and the
 * keyboard surface behind it decides the final colour. Gradients and stock presets keep their own
 * values.
 */
internal fun Int.asTranslucentKeycap(): Int = alpha(0.55f)

@Serializable
sealed class Theme : Parcelable {

    abstract val name: String
    abstract val isDark: Boolean

    abstract val backgroundColor: Int
    abstract val barColor: Int
    abstract val keyboardColor: Int

    abstract val keyBackgroundColor: Int
    abstract val keyTextColor: Int

    //  Color of candidate text
    abstract val candidateTextColor: Int
    abstract val candidateLabelColor: Int
    abstract val candidateCommentColor: Int

    abstract val altKeyBackgroundColor: Int
    abstract val altKeyTextColor: Int

    abstract val accentKeyBackgroundColor: Int
    abstract val accentKeyTextColor: Int

    abstract val keyPressHighlightColor: Int
    abstract val keyShadowColor: Int

    abstract val popupBackgroundColor: Int
    abstract val popupTextColor: Int

    abstract val spaceBarColor: Int
    abstract val dividerColor: Int
    abstract val clipboardEntryColor: Int

    abstract val genericActiveBackgroundColor: Int
    abstract val genericActiveForegroundColor: Int

    open fun backgroundDrawable(keyBorder: Boolean = false): Drawable {
        return ColorDrawable(if (keyBorder) backgroundColor else keyboardColor)
    }

    /** Per-input-view palette; never persisted, never resets input state. */
    @Parcelize
    class Runtime(var source: Theme) : Theme() {
        @kotlinx.parcelize.IgnoredOnParcel
        private val bindings=java.util.WeakHashMap<Any,MutableList<(Any,Theme)->Unit>>()
        @Suppress("UNCHECKED_CAST")
        fun <T:Any> bind(target:T, apply:(T,Theme)->Unit) {
            bindings.getOrPut(target) { mutableListOf() }.add { v,t -> apply(v as T,t) }
            apply(target,this)
        }
        @kotlinx.parcelize.IgnoredOnParcel
        internal var accent: KeyboardAccent? = null
            private set

        fun update(value: Theme, primary: Int? = null) {
            if (source == value && primary == accent?.color) return
            source = value
            accent = primary?.let { KeyboardAccent(value, it) }
            bindings.entries.map { it.key to it.value.toList() }.forEach { (target,list) -> list.forEach { it(target,this) } }
        }
        override fun backgroundDrawable(keyBorder:Boolean):Drawable=source.backgroundDrawable(keyBorder)
        override val name get()=source.name
        override val isDark get()=source.isDark
        override val backgroundColor get() = accent?.deck ?: source.backgroundColor
        override val barColor get() = accent?.bar ?: source.barColor
        override val keyboardColor get() = accent?.keyboard ?: source.keyboardColor
        override val keyBackgroundColor get() = accent?.letter ?: source.keyBackgroundColor
        override val keyTextColor get()=source.keyTextColor
        override val candidateTextColor get()=source.candidateTextColor
        override val candidateLabelColor get()=source.candidateLabelColor
        override val candidateCommentColor get()=source.candidateCommentColor
        override val altKeyBackgroundColor get() = accent?.function ?: source.altKeyBackgroundColor
        override val altKeyTextColor get()=source.altKeyTextColor
        override val accentKeyBackgroundColor get() = accent?.action ?: source.accentKeyBackgroundColor
        override val accentKeyTextColor get() = accent?.actionInk ?: source.accentKeyTextColor
        override val keyPressHighlightColor get() = accent?.highlight ?: source.keyPressHighlightColor
        override val keyShadowColor get()=source.keyShadowColor
        override val popupBackgroundColor get() = accent?.popup ?: source.popupBackgroundColor
        override val popupTextColor get()=source.popupTextColor
        override val spaceBarColor get() = accent?.space ?: source.spaceBarColor
        override val dividerColor get()=source.dividerColor
        override val clipboardEntryColor get() = accent?.clipboard ?: source.clipboardEntryColor
        override val genericActiveBackgroundColor get() = accent?.selection ?: source.genericActiveBackgroundColor
        override val genericActiveForegroundColor get() = accent?.selectionInk ?: source.genericActiveForegroundColor
    }

    @Serializable
    @Parcelize
    data class Custom(
        override val name: String,
        override val isDark: Boolean,
        /**
         * absolute paths of cropped and src png files
         */
        val backgroundImage: CustomBackground?,
        override val backgroundColor: Int,
        override val barColor: Int,
        override val keyboardColor: Int,
        override val keyBackgroundColor: Int,
        override val keyTextColor: Int,
        override val candidateTextColor: Int,
        override val candidateLabelColor: Int,
        override val candidateCommentColor: Int,
        override val altKeyBackgroundColor: Int,
        override val altKeyTextColor: Int,
        override val accentKeyBackgroundColor: Int,
        override val accentKeyTextColor: Int,
        override val keyPressHighlightColor: Int,
        override val keyShadowColor: Int,
        override val popupBackgroundColor: Int,
        override val popupTextColor: Int,
        override val spaceBarColor: Int,
        override val dividerColor: Int,
        override val clipboardEntryColor: Int,
        override val genericActiveBackgroundColor: Int,
        override val genericActiveForegroundColor: Int,
        // The stable name above continues to identify the theme, its files and all preferences.
        val displayName: String? = null
    ) : Theme() {
        @Parcelize
        @Serializable
        data class CustomBackground(
            val croppedFilePath: String,
            val srcFilePath: String,
            val brightness: Int = 70,
            val cropRect: @Serializable(RectSerializer::class) Rect?,
            val cropRotation: Int = 0,
            val videoLoop: Boolean = false,
            val videoStartMs: Long = 0,
            val videoEndMs: Long = 0,
            val videoDurationMs: Long = 0
        ) : Parcelable {
            fun toDrawable(): Drawable? {
                val cropped = File(croppedFilePath)
                if (!cropped.exists()) return null
                val bitmap = cropped.inputStream().use { BitmapFactory.decodeStream(it) } ?: return null
                return BitmapDrawable(appContext.resources, bitmap).apply {
                    colorFilter = DarkenColorFilter(100 - brightness)
                }
            }
        }

        override fun backgroundDrawable(keyBorder: Boolean): Drawable {
            return backgroundImage?.toDrawable() ?: super.backgroundDrawable(keyBorder)
        }

    }

    @Parcelize
    data class Builtin(
        override val name: String,
        override val isDark: Boolean,
        override val backgroundColor: Int,
        override val barColor: Int,
        override val keyboardColor: Int,
        override val keyBackgroundColor: Int,
        override val keyTextColor: Int,
        override val candidateTextColor: Int,
        override val candidateLabelColor: Int,
        override val candidateCommentColor: Int,
        override val altKeyBackgroundColor: Int,
        override val altKeyTextColor: Int,
        override val accentKeyBackgroundColor: Int,
        override val accentKeyTextColor: Int,
        override val keyPressHighlightColor: Int,
        override val keyShadowColor: Int,
        override val popupBackgroundColor: Int,
        override val popupTextColor: Int,
        override val spaceBarColor: Int,
        override val dividerColor: Int,
        override val clipboardEntryColor: Int,
        override val genericActiveBackgroundColor: Int,
        override val genericActiveForegroundColor: Int,
        /**
         * Two or more ARGB stops select the shared gradient background.
         */
        val gradientColors: List<Int>? = null,
        /** Index into `GradientDrawable.Orientation.values()` when [gradientColors] is set. */
        val gradientOrientation: Int = 0,
        /** Asset for the theme cover and device cards. Keyboard surfaces use the sampled palette. */
        val backgroundAsset: String? = null
    ) : Theme() {

        // an alias to use 0xAARRGGBB color literal in code
        // because kotlin compiler treats `0xff000000` as Long, not Int
        constructor(
            name: String,
            isDark: Boolean,
            backgroundColor: Number,
            barColor: Number,
            keyboardColor: Number,
            keyBackgroundColor: Number,
            keyTextColor: Number,
            candidateTextColor: Number,
            candidateLabelColor: Number,
            candidateCommentColor: Number,
            altKeyBackgroundColor: Number,
            altKeyTextColor: Number,
            accentKeyBackgroundColor: Number,
            accentKeyTextColor: Number,
            keyPressHighlightColor: Number,
            keyShadowColor: Number,
            popupBackgroundColor: Number,
            popupTextColor: Number,
            spaceBarColor: Number,
            dividerColor: Number,
            clipboardEntryColor: Number,
            genericActiveBackgroundColor: Number,
            genericActiveForegroundColor: Number,
            gradientColors: List<Int>? = null,
            gradientOrientation: Int = 0,
            backgroundAsset: String? = null
        ) : this(
            name,
            isDark,
            backgroundColor.toInt(),
            barColor.toInt(),
            keyboardColor.toInt(),
            keyBackgroundColor.toInt(),
            keyTextColor.toInt(),
            candidateTextColor.toInt(),
            candidateLabelColor.toInt(),
            candidateCommentColor.toInt(),
            altKeyBackgroundColor.toInt(),
            altKeyTextColor.toInt(),
            accentKeyBackgroundColor.toInt(),
            accentKeyTextColor.toInt(),
            keyPressHighlightColor.toInt(),
            keyShadowColor.toInt(),
            popupBackgroundColor.toInt(),
            popupTextColor.toInt(),
            spaceBarColor.toInt(),
            dividerColor.toInt(),
            clipboardEntryColor.toInt(),
            genericActiveBackgroundColor.toInt(),
            genericActiveForegroundColor.toInt(),
            gradientColors,
            gradientOrientation,
            backgroundAsset
        )

        fun deriveCustomNoBackground(name: String) = Custom(
            name,
            isDark,
            null,
            backgroundColor,
            barColor,
            keyboardColor,
            // A custom theme (whatever template it was derived from) keeps the same 55 % keycap
            // as the photo presets, so "My themes" tiles never differ in depth.
            keyBackgroundColor.asTranslucentKeycap(),
            keyTextColor,
            candidateTextColor,
            candidateLabelColor,
            candidateCommentColor,
            altKeyBackgroundColor.asTranslucentKeycap(),
            altKeyTextColor,
            accentKeyBackgroundColor,
            accentKeyTextColor,
            keyPressHighlightColor,
            keyShadowColor,
            popupBackgroundColor,
            popupTextColor,
            spaceBarColor.asTranslucentKeycap(),
            dividerColor,
            clipboardEntryColor,
            genericActiveBackgroundColor,
            genericActiveForegroundColor
        )

        fun deriveCustomBackground(
            name: String,
            croppedBackgroundImage: String,
            originBackgroundImage: String,
            brightness: Int = 70,
            cropBackgroundRect: Rect? = null,
            cropBackgroundRotation: Int = 0
        ) = Custom(
            name,
            isDark,
            Custom.CustomBackground(
                croppedBackgroundImage,
                originBackgroundImage,
                brightness,
                cropBackgroundRect,
                cropBackgroundRotation
            ),
            backgroundColor,
            barColor,
            keyboardColor,
            // A custom theme (whatever template it was derived from) keeps the same 55 % keycap
            // as the photo presets, so "My themes" tiles never differ in depth.
            keyBackgroundColor.asTranslucentKeycap(),
            keyTextColor,
            candidateTextColor,
            candidateLabelColor,
            candidateCommentColor,
            altKeyBackgroundColor.asTranslucentKeycap(),
            altKeyTextColor,
            accentKeyBackgroundColor,
            accentKeyTextColor,
            keyPressHighlightColor,
            keyShadowColor,
            popupBackgroundColor,
            popupTextColor,
            spaceBarColor.asTranslucentKeycap(),
            dividerColor,
            clipboardEntryColor,
            genericActiveBackgroundColor,
            genericActiveForegroundColor
        )

        override fun backgroundDrawable(keyBorder: Boolean): Drawable {
            return if (hasGradient) GradientBackdrop(this, allowMotion = false)
                else super.backgroundDrawable(keyBorder)
        }
    }

    @Parcelize
    data class Monet(
        override val name: String,
        override val isDark: Boolean,
        override val backgroundColor: Int,
        override val barColor: Int,
        override val keyboardColor: Int,
        override val keyBackgroundColor: Int,
        override val keyTextColor: Int,
        override val candidateTextColor: Int,
        override val candidateLabelColor: Int,
        override val candidateCommentColor: Int,
        override val altKeyBackgroundColor: Int,
        override val altKeyTextColor: Int,
        override val accentKeyBackgroundColor: Int,
        override val accentKeyTextColor: Int,
        override val keyPressHighlightColor: Int,
        override val keyShadowColor: Int,
        override val popupBackgroundColor: Int,
        override val popupTextColor: Int,
        override val spaceBarColor: Int,
        override val dividerColor: Int,
        override val clipboardEntryColor: Int,
        override val genericActiveBackgroundColor: Int,
        override val genericActiveForegroundColor: Int
    ) : Theme() {
        constructor(
            isDark: Boolean,
            surfaceContainer: Int,
            surfaceContainerHigh: Int,
            surfaceBright: Int,
            onSurface: Int,
            primary: Int,
            onPrimary: Int,
            secondaryContainer: Int,
            onSurfaceVariant: Int,
        ) : this(
            name = "Monet" + if (isDark) "Dark" else "Light",
            isDark = isDark,
            backgroundColor = surfaceContainer,
            barColor = surfaceContainerHigh,
            keyboardColor = surfaceContainer,
            keyBackgroundColor = surfaceBright,
            keyTextColor = onSurface,
            candidateTextColor = onSurface,
            candidateLabelColor = onSurface,
            candidateCommentColor = onSurfaceVariant,
            altKeyBackgroundColor = secondaryContainer,
            altKeyTextColor = onSurfaceVariant,
            accentKeyBackgroundColor = primary,
            accentKeyTextColor = onPrimary,
            keyPressHighlightColor = onSurface.alpha(if (isDark) 0.2f else 0.12f),
            keyShadowColor = 0x000000,
            popupBackgroundColor = surfaceContainer,
            popupTextColor = onSurface,
            spaceBarColor = surfaceBright,
            dividerColor = surfaceBright,
            clipboardEntryColor = surfaceBright,
            genericActiveBackgroundColor = primary,
            genericActiveForegroundColor = onPrimary
        )

        @OptIn(ExperimentalStdlibApi::class)
        fun toCustom() = Custom(
            name = name + "#" + this.accentKeyBackgroundColor.toHexString(), // Use primary color as identifier
            isDark = isDark,
            backgroundImage = null,
            backgroundColor = backgroundColor,
            barColor = barColor,
            keyboardColor = keyboardColor,
            keyBackgroundColor = keyBackgroundColor,
            keyTextColor = keyTextColor,
            candidateTextColor = candidateTextColor,
            candidateLabelColor = candidateLabelColor,
            candidateCommentColor = candidateCommentColor,
            altKeyBackgroundColor = altKeyBackgroundColor,
            altKeyTextColor = altKeyTextColor,
            accentKeyBackgroundColor = accentKeyBackgroundColor,
            accentKeyTextColor = accentKeyTextColor,
            keyPressHighlightColor = keyPressHighlightColor,
            keyShadowColor = keyShadowColor,
            popupBackgroundColor = popupBackgroundColor,
            popupTextColor = popupTextColor,
            spaceBarColor = spaceBarColor,
            dividerColor = dividerColor,
            clipboardEntryColor = clipboardEntryColor,
            genericActiveBackgroundColor = genericActiveBackgroundColor,
            genericActiveForegroundColor = genericActiveForegroundColor
        )
    }
}

/** The live deck and previews must resolve the same palette, including during a runtime swap. */
internal val Theme.separateDeck: Boolean
    get() = when (this) {
        is Theme.Runtime -> source.separateDeck
        is Theme.Builtin -> backgroundAsset != null || hasGradient
        is Theme.Custom -> backgroundImage != null
        else -> false
    }

internal val Theme.hasGradient: Boolean
    get() = when (this) {
        is Theme.Runtime -> source.hasGradient
        is Theme.Builtin -> (gradientColors?.size ?: 0) >= 2
        else -> false
    }

internal fun Theme.keyboardBackdrop(
    context: Context, keyBorder: Boolean, draft: KeycapStyle? = null, photo: Drawable? = null,
    allowMotion: Boolean = false
): Drawable = KeyboardAppearance.capture(context, this, keyBorder, draft)
    .backdrop(context, photo, allowMotion)

/** Shared artwork for gallery covers and optional celestial animation. */
internal object ThemeSceneryBackdrop {

    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    private var generation = 0L
    fun trim() = synchronized(cache) {
        generation++
        cache.evictAll()
    }

    // Keep the original NASA files intact. Exclude the scan border and the Hubble mosaic gap.
    private fun viewport(asset: String, image: Bitmap): Bitmap {
        val w = image.width
        val h = image.height
        return when (asset) {
            "theme/scenery/halley.jpg" -> Bitmap.createBitmap(image, w / 9, h / 20, w * 7 / 9, h * 9 / 10)
            "theme/scenery/capricornus.jpg" -> Bitmap.createBitmap(image, 0, h * 52 / 100, w, h * 48 / 100)
            else -> image
        }
    }

    fun bitmap(asset: String): Bitmap? = decode(asset, false)

    /** Share the gallery sample with the small blurred toolbar and moving planetary discs. */
    fun previewBitmap(asset: String): Bitmap? = decode(asset, true)

    private fun decode(asset: String, thumbnail: Boolean): Bitmap? {
        val key = if (thumbnail) "tile:$asset" else asset
        val started = synchronized(cache) {
            cache.get(key)?.let { return it }
            generation
        }
        val bitmap = try {
            val options = BitmapFactory.Options()
            if (thumbnail) {
                options.inJustDecodeBounds = true
                appContext.assets.open(asset).use { BitmapFactory.decodeStream(it, null, options) }
                options.inJustDecodeBounds = false
                options.inSampleSize = 1
                val edge = maxOf(options.outWidth, options.outHeight)
                while (edge > 768L * options.inSampleSize) options.inSampleSize *= 2
            }
            appContext.assets.open(asset).use { BitmapFactory.decodeStream(it, null, options) }
                ?.let { viewport(asset, it) }
        } catch (t: Throwable) {
            Timber.w(t, "Could not decode scenery backdrop %s", asset)
            null
        }
        if (bitmap != null) synchronized(cache) {
            // A memory trim during IO must not immediately repopulate the cache.
            if (started == generation) cache.put(key, bitmap)
        }
        return bitmap
    }

    fun thumbnail(asset: String): Drawable? = previewBitmap(asset)?.let { bitmap ->
        BitmapDrawable(appContext.resources, bitmap).apply { gravity = Gravity.FILL }
    }
}
