/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import org.fcitx.fcitx5.android.ui.common.settingsFill
import org.fcitx.fcitx5.android.ui.common.materialDialogBuilder
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import org.fcitx.fcitx5.android.data.theme.ThemeVideoImporter
import org.fcitx.fcitx5.android.data.theme.KeycapStyle
import org.fcitx.fcitx5.android.data.theme.ThemeTint
import android.widget.LinearLayout
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeFilesManager
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.ui.common.withLoadingDialog
import org.fcitx.fcitx5.android.ui.main.CropImageActivity.CropContract
import org.fcitx.fcitx5.android.ui.main.CropImageActivity.CropOption
import org.fcitx.fcitx5.android.ui.main.CropImageActivity.CropResult
import org.fcitx.fcitx5.android.utils.item
import org.fcitx.fcitx5.android.utils.parcelable
import org.fcitx.fcitx5.android.utils.toast
import splitties.dimensions.dp
import splitties.resources.color
import splitties.resources.resolveThemeAttribute
import splitties.resources.styledColor
import splitties.resources.styledDrawable
import splitties.views.backgroundColor
import splitties.views.bottomPadding
import splitties.views.dsl.constraintlayout.before
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.dsl.core.wrapInScrollView
import splitties.views.gravityVerticalCenter
import splitties.views.horizontalPadding
import splitties.views.textAppearance
import splitties.views.topPadding
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class CustomThemeActivity : AppCompatActivity() {

    sealed interface BackgroundResult : Parcelable {
        @Parcelize
        data class Updated(val theme: Theme.Custom) : BackgroundResult

        @Parcelize
        data class Created(val theme: Theme.Custom) : BackgroundResult

        @Parcelize
        data class Deleted(val name: String) : BackgroundResult
    }

    class Contract : ActivityResultContract<Theme.Custom?, BackgroundResult?>() {
        override fun createIntent(context: Context, input: Theme.Custom?): Intent =
            Intent(context, CustomThemeActivity::class.java).apply {
                putExtra(ORIGIN_THEME, input)
            }

        override fun parseResult(resultCode: Int, intent: Intent?): BackgroundResult? =
            intent?.parcelable(RESULT)
    }

    private val toolbar by lazy {
        view(::Toolbar) {
            backgroundColor = styledColor(com.google.android.material.R.attr.colorSurface)
            elevation = 0f
        }
    }

    private lateinit var comparisonUi: ThemeVariantComparisonUi

    private fun createTextView(@StringRes string: Int? = null, ripple: Boolean = false) = textView {
        if (string != null) {
            setText(string)
        }
        gravity = gravityVerticalCenter
        textAppearance = resolveThemeAttribute(android.R.attr.textAppearanceListItem)
        horizontalPadding = dp(16)
        if (ripple) {
            background = styledDrawable(android.R.attr.selectableItemBackground)
        }
    }

    private lateinit var styleDraft: KeycapStyle
    private var rendering = false
    private val colorOwner = Any()
    private var colorControls: LinearLayout? = null
    private var paintedColor: Int? = null
    private fun syncColor() {
        if (!this::theme.isInitialized || !this::styleDraft.isInitialized ||
            !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        ThemeManager.previewColor(colorOwner, theme, styleDraft.primaryColor)
        val color = styleDraft.primaryColor ?: theme.accentKeyBackgroundColor
        val controls = colorControls ?: return
        if (color == paintedColor) return
        paintedColor = color
        val surface = styledColor(com.google.android.material.R.attr.colorSurface)
        ThemeAdjustmentControls.tintControls(controls,
            org.fcitx.fcitx5.android.data.theme.ContrastCheck.readableTint(color, surface), surface)
    }

    override fun onStart() {
        super.onStart()
        syncColor()
    }

    override fun onStop() {
        ThemeManager.endColorPreview(colorOwner)
        super.onStop()
    }

    private fun renderStyle() {
        if (rendering) return
        rendering = true
        comparisonUi.root.postOnAnimation {
            rendering = false
            if (!isDestroyed && !isFinishing) {
                comparisonUi.render(styleDraft)
                syncColor()
            }
        }
    }

    private val videoControls by lazy {
        VideoRangeControls(this) { start, end ->
            val bg = theme.backgroundImage
            if (bg != null && bg.videoLoop) {
                theme = theme.copy(backgroundImage = bg.copy(videoStartMs = start, videoEndMs = end))
                comparisonUi.previewVideo(theme, styleDraft)
            }
        }
    }
    private val controlBinders = mutableListOf<() -> Unit>()
    private val changePhoto by lazy {
        createTextView(if (Build.VERSION.SDK_INT >= 28) R.string.theme_media_change else R.string.photo_change, true)
    }
    private val scrollView by lazy {
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))

            fun group(vararg rows: View) {
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(22f)
                        settingsFill(context, androidx.core.content.ContextCompat.getColor(context, R.color.settings_header))
                    }
                    clipToOutline = true
                    rows.forEach { addView(it, -1, if (it is LinearLayout) -2 else dp(52)) }
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
            }
            if (newCreated && theme.backgroundImage != null) group(changePhoto)
            val controls = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(16), dp(12), 0)
            }
            colorControls = controls
            controls.addView(videoControls, -1, -2)
            videoControls.sync(theme)
            ThemeAdjustmentControls.bind(controls, theme,
                styledColor(com.google.android.material.R.attr.colorOnSurface),
                styledColor(com.google.android.material.R.attr.colorOnSurfaceVariant),
                androidx.core.content.ContextCompat.getColor(context, R.color.settings_accent),
                controlBinders, { styleDraft }, { styleDraft = it }, { backgroundStates.swatches },
                currentTheme = { theme }, resetRange = videoControls::resetRange, render = ::renderStyle)
            group(controls)
        }.wrapInScrollView { isFillViewport = true }
    }

    private val ui by lazy {
        constraintLayout {
            add(toolbar, lParams(matchParent, wrapContent) {
                topOfParent()
                centerHorizontally()
            })
            val pinned = resources.configuration.screenHeightDp >= 650 &&
                resources.configuration.screenHeightDp > resources.configuration.screenWidthDp * 1.5
            if (!pinned) {
                (scrollView.getChildAt(0) as LinearLayout)
                    .addView(comparisonUi.root, 0, LinearLayout.LayoutParams(-1, -2))
            } else add(comparisonUi.root, lParams(matchConstraints, wrapContent) {
                below(toolbar, dp(12))
                centerHorizontally(dp(16))
            })
            add(scrollView, lParams {
                below(if (pinned) comparisonUi.root else toolbar)
                centerHorizontally()
                bottomOfParent()
            })
        }
    }

    private var newCreated = true
    private var awaitingPhoto = false

    override fun onSaveInstanceState(outState: Bundle) {
        if (this::styleDraft.isInitialized) outState.putIntArray("styleDraft", styleDraft.toState())
        outState.putBoolean("awaitingPhoto", awaitingPhoto)
        videoUri?.let { outState.putString("pendingVideo", it.toString()) }
        if (this::theme.isInitialized) theme.backgroundImage?.takeIf { it.videoLoop }?.let {
            outState.putLongArray("videoRange", longArrayOf(it.videoStartMs, it.videoEndMs))
            outState.putBoolean("videoPlaying", styleDraft.photoMotion)
        }
        super.onSaveInstanceState(outState)
    }


    private lateinit var theme: Theme.Custom
    private class BackgroundStates {
        lateinit var launcher: ActivityResultLauncher<CropOption>
        var draftUri: Uri? = null
        var stagedPhoto: File? = null
        var cropRect: Rect? = null
        var cropRotation: Int = 0
        var cropChanged: Boolean = false
        var swatches = emptyList<ThemeTint>()
        lateinit var croppedBitmap: Bitmap
        lateinit var filteredDrawable: BitmapDrawable
        fun previewDrawable(): BitmapDrawable? = if (::filteredDrawable.isInitialized) filteredDrawable else null
        lateinit var srcImageFile: File
        lateinit var croppedImageFile: File
    }

    private val backgroundStates by lazy { BackgroundStates() }

    private inline fun whenHasBackground(
        block: BackgroundStates.(Theme.Custom.CustomBackground) -> Unit,
    ) {
        if (theme.backgroundImage != null)
            block(backgroundStates, theme.backgroundImage!!)
    }

    private var persisted = false
    private var applying = false
    private var backgroundPathsReady = false
    private var pendingSrcImageFile: File? = null
    private var debugSourceUri: Uri? = null
    private var videoUri: Uri? = null
    private var restoredRange: LongArray? = null
    private var restoredMotion = true
    override fun onCreate(savedInstanceState: Bundle?) {
        val active = org.fcitx.fcitx5.android.data.theme.ThemeManager.activeTheme
        val characterStyle = org.fcitx.fcitx5.android.data.theme.CharacterSettingsTheme.style(active)
        setTheme(if (characterStyle != 0) characterStyle else R.style.Theme_FcitxSettingsTheme)
        delegate.localNightMode = if (active.isDark) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
        super.onCreate(savedInstanceState)
        org.fcitx.fcitx5.android.ui.main.SettingsPalette.resolve(active, active.isDark)
            .applyTo(this, characterStyle)
        // M-56 automation seam: debug builds can start the editor with a local source image while
        // still going through the real crop screen. Release builds ignore the extra.
        debugSourceUri = if (BuildConfig.DEBUG) {
            intent?.getStringExtra(EXTRA_DEBUG_SOURCE)?.let(Uri::parse) ?: intent?.data
        } else null
        // recover from bundle
        val originTheme = intent?.parcelable<Theme.Custom>(ORIGIN_THEME)?.also { t ->
            theme = t
            newCreated = false
            whenHasBackground {
                croppedImageFile = File(it.croppedFilePath)
                srcImageFile = File(it.srcFilePath)
                backgroundPathsReady = true
                cropRect = it.cropRect
                cropRotation = it.cropRotation
                val cropped = BitmapFactory.decodeFile(it.croppedFilePath)
                if (cropped == null) {
                    toast(IllegalStateException(getString(R.string.exception_theme_cropped_image)))
                    finish()
                    return
                }
                croppedBitmap = cropped
                filteredDrawable = BitmapDrawable(resources, cropped)
            }
        }
        // create new
        if (originTheme == null) {
            val (n, c, s) = ThemeFilesManager.newCustomBackgroundImages()
            backgroundStates.apply {
                croppedImageFile = c
                srcImageFile = s
            }
            backgroundPathsReady = true
            // Derive the photo palette once in the active global mode. Existing themes retain
            // their own colours when edited; opening the editor must not overwrite them.
            val preset = if (active.isDark) ThemePreset.TransparentDark else ThemePreset.TransparentLight
            theme = preset.deriveCustomBackground(n, c.path, s.path, brightness = 100)
        }
        styleDraft = savedInstanceState?.getIntArray("styleDraft")?.let { KeycapStyle.fromState(it) }
            ?: KeycapStyle.read(this, theme.name)
        restoredRange = savedInstanceState?.getLongArray("videoRange")
        restoredMotion = savedInstanceState?.getBoolean("videoPlaying", true) ?: true
        if (!newCreated && restoredRange != null) {
            theme = theme.copy(backgroundImage = theme.backgroundImage?.copy(
                videoStartMs = restoredRange!![0], videoEndMs = restoredRange!![1]))
            styleDraft = styleDraft.copy(photoMotion = restoredMotion)
        }
        comparisonUi = ThemeVariantComparisonUi(this, theme)
        renderStyle()
        awaitingPhoto = savedInstanceState?.getBoolean("awaitingPhoto") == true
        videoUri = savedInstanceState?.getString("pendingVideo")?.let(Uri::parse)
        if (newCreated && (!awaitingPhoto || videoUri != null)) {
            comparisonUi.onSizeMeasured = { w, h ->
                val source = videoUri ?: debugSourceUri
                if (Build.VERSION.SDK_INT >= 28 && source != null && (videoUri != null ||
                    source.lastPathSegment?.endsWith(".mp4", ignoreCase = true) == true)) {
                    importVideo(source, w, h)
                } else backgroundStates.launchCrop(w, h)
            }
        }
        // Register before setContentView so the first onSizeMeasured callback can launch the picker.
        backgroundStates.launcher = registerForActivityResult(CropContract()) { result ->
            awaitingPhoto = false
            when (result) {
                CropResult.Fail -> if (backgroundStates.previewDrawable() == null) cancel()
                is CropResult.Success -> lifecycleScope.withLoadingDialog(this) {
                    val bitmap = withContext(Dispatchers.IO) { decodeCrop(result) }
                    if (isFinishing || isDestroyed || bitmap == null) result.stagedPhoto?.delete()
                    if (isFinishing || isDestroyed) return@withLoadingDialog
                    if (bitmap == null) {
                        toast(IllegalStateException(getString(R.string.exception_theme_cropped_image)))
                        if (backgroundStates.previewDrawable() == null) cancel()
                        return@withLoadingDialog
                    }
                    val replacing = result.srcUri != backgroundStates.draftUri &&
                        result.srcUri != Uri.fromFile(backgroundStates.srcImageFile)
                    if (replacing) {
                        backgroundStates.stagedPhoto?.delete()
                        backgroundStates.stagedPhoto = result.stagedPhoto
                        backgroundStates.draftUri = result.srcUri
                        videoUri = null
                        if (theme.backgroundImage?.videoLoop == true) {
                            styleDraft = styleDraft.copy(photoMotion = false)
                        }
                        theme = theme.copy(backgroundImage = theme.backgroundImage?.copy(
                            videoLoop = false, videoDurationMs = 0, videoStartMs = 0, videoEndMs = 0, srcFilePath = backgroundStates.srcImageFile.absolutePath))
                    }
                    backgroundStates.cropRect = result.rect
                    backgroundStates.cropRotation = result.rotation
                    backgroundStates.cropChanged = true
                    if (replacing) {
                        val palette = withContext(Dispatchers.Default) { derivePalette(bitmap) }
                        theme = CustomThemePalette.applyTo(theme, palette.variant(theme.isDark))
                    }
                    replaceCroppedBitmap(bitmap)
                    backgroundStates.updateState()
                }
            }
        }
        enableEdgeToEdge()
        ViewCompat.setOnApplyWindowInsetsListener(ui) { _, windowInsets ->
            val statusBars = windowInsets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars())
            ui.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                leftMargin = navBars.left
                rightMargin = navBars.right
            }
            toolbar.topPadding = statusBars.top
            scrollView.bottomPadding = navBars.bottom
            windowInsets
        }
        // show Activity label on toolbar
        setSupportActionBar(toolbar)
        supportActionBar?.title = originTheme?.let { ThemeLabels.custom(this, it) }
            ?: getString(R.string.theme_gallery_custom)
        // show back button
        supportActionBar!!.setDisplayHomeAsUpEnabled(true)
        setContentView(ui)
        changePhoto.setOnClickListener {
            backgroundStates.launchCrop(comparisonUi.intrinsicWidth, comparisonUi.intrinsicHeight, replace = true)
        }
        if (!newCreated) {
            whenHasBackground {
                updateState()
            }
        }

        onBackPressedDispatcher.addCallback {
            cancel()
        }
    }

    private fun decodeCrop(result: CropResult.Success): Bitmap? {
        val file = result.file
        return try {
            BitmapFactory.decodeFile(file.path)
        } finally {
            file.delete()
        }
    }

    private suspend fun replaceCroppedBitmap(bitmap: Bitmap) {
        // The edited image is still in memory. Its file may not exist or may hold the previous crop.
        val colors = withContext(Dispatchers.Default) { ThemeSwatches.fromBitmap(bitmap) }
        if (backgroundStates.previewDrawable() != null) {
            styleDraft = styleDraft.copy(tints = emptyList(), primaryColorIndex = -1)
        }
        backgroundStates.swatches = ThemeSwatches.surfaces(theme, colors)
        backgroundStates.croppedBitmap = bitmap
        backgroundStates.filteredDrawable = BitmapDrawable(resources, bitmap)
    }

    private fun derivePalette(bitmap: Bitmap): CustomThemePalette.Result {
        val result = runCatching {
            CustomThemePalette.derive(samplePixels(bitmap))
        }.getOrElse {
            Log.w(TAG, "palette sampling failed, using fallback", it)
            CustomThemePalette.fallback()
        }
        return result
    }

    /** Sample at most 64×64 pixels: enough for statistics, never a full-size bitmap copy. */
    private fun samplePixels(bitmap: Bitmap): IntArray {
        val scale = min(1f, 64f / max(bitmap.width, bitmap.height))
        val width = max(1, (bitmap.width * scale).roundToInt())
        val height = max(1, (bitmap.height * scale).roundToInt())
        val scaled = if (width == bitmap.width && height == bitmap.height) bitmap
        else Bitmap.createScaledBitmap(bitmap, width, height, true)
        return try {
            IntArray(width * height).also {
                scaled.getPixels(it, 0, width, 0, 0, width, height)
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private val mediaPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            awaitingPhoto = false
            if (backgroundStates.previewDrawable() == null) cancel()
            return@registerForActivityResult
        }
        val width = comparisonUi.intrinsicWidth
        val height = comparisonUi.intrinsicHeight
        if (Build.VERSION.SDK_INT >= 28 && runCatching { contentResolver.getType(uri) }
                .getOrNull()?.startsWith("video/") == true) {
            importVideo(uri, width, height)
        } else {
            backgroundStates.launcher.launch(CropOption.Edit(width, height, uri))
        }
    }

    @androidx.annotation.RequiresApi(28)
    private fun importVideo(uri: Uri, width: Int, height: Int) {
        awaitingPhoto = true
        videoUri = uri
        lifecycleScope.withLoadingDialog(this, R.string.theme_video_processing) {
            var temporary: File? = null
            try {
                val (poster, palette, duration) = withContext(Dispatchers.IO) {
                    val file = File.createTempFile("theme-video-", ".tmp", cacheDir)
                    temporary = file
                    val (frame, length) = ThemeVideoImporter.stage(this@CustomThemeActivity, uri, file, width, height)
                    Triple(frame, derivePalette(frame), length)
                }
                if (isFinishing || isDestroyed) return@withLoadingDialog
                val loop = checkNotNull(temporary)
                val previous = backgroundStates.stagedPhoto
                theme = CustomThemePalette.applyTo(theme, palette.variant(theme.isDark))
                theme = theme.copy(backgroundImage = checkNotNull(theme.backgroundImage).copy(
                    videoLoop = true, videoDurationMs = duration,
                    videoStartMs = restoredRange?.get(0) ?: 0, videoEndMs = restoredRange?.get(1) ?: 0,
                    srcFilePath = loop.absolutePath, cropRect = null, cropRotation = 0))
                backgroundStates.apply {
                    draftUri = Uri.fromFile(loop)
                    stagedPhoto = loop
                    cropRect = null
                    cropRotation = 0
                    cropChanged = true
                }
                temporary = null
                replaceCroppedBitmap(poster)
                styleDraft = styleDraft.copy(photoMotion = restoredMotion)
                restoredRange = null
                restoredMotion = true
                backgroundStates.updateState()
                previous?.delete()
            } catch (e: java.util.concurrent.CancellationException) {
                throw e
            } catch (failure: Exception) {
                if (!isFinishing && !isDestroyed) {
                    if (theme.backgroundImage?.videoLoop != true) videoUri = null
                    toast(if (failure is ThemeVideoImporter.TooLarge) R.string.theme_video_limit else R.string.theme_video_error)
                    if (backgroundStates.previewDrawable() == null) cancel()
                }
            } finally {
                temporary?.delete()
                awaitingPhoto = false
            }
        }
    }

    private fun BackgroundStates.launchCrop(w: Int, h: Int, replace: Boolean = false) {
        if (w <= 0 || h <= 0 || awaitingPhoto) return
        awaitingPhoto = true
        val debugSource = debugSourceUri
        if (replace || (newCreated && draftUri == null && debugSource == null)) {
            if (Build.VERSION.SDK_INT >= 28) {
                try {
                    mediaPicker.launch(arrayOf("image/*", "video/*"))
                } catch (_: android.content.ActivityNotFoundException) {
                    launcher.launch(CropOption.New(w, h))
                }
            } else launcher.launch(CropOption.New(w, h))
        } else {
            launcher.launch(
                CropOption.Edit(
                    width = w,
                    height = h,
                    sourceUri = draftUri ?: debugSource ?: Uri.fromFile(srcImageFile),
                    initialRect = cropRect,
                    initialRotation = cropRotation
                )
            )
        }
    }

    private fun BackgroundStates.updateState() {
        controlBinders.forEach { it() }
        videoControls.sync(theme)
        comparisonUi.setSelectedTheme(theme, previewDrawable())
        renderStyle()
    }

    private fun cancel() {
        cleanupNewThemeFiles()
        setResult(
            RESULT_CANCELED,
            Intent().apply { putExtra(RESULT, null as BackgroundResult?) }
        )
        finish()
    }

    /** A cancelled "new theme" leaves no cropped/source image behind. */
    private fun cleanupNewThemeFiles() {
        if (!newCreated || !backgroundPathsReady) return
        runCatching { backgroundStates.croppedImageFile.delete() }
        runCatching { ThemeFilesManager.releaseSource(backgroundStates.srcImageFile) }
        pendingSrcImageFile?.let { runCatching { it.delete() } }
        pendingSrcImageFile = null
    }

    private fun done() {
        if (applying || awaitingPhoto || (theme.backgroundImage != null && backgroundStates.previewDrawable() == null)) return
        applying = true
        lifecycleScope.withLoadingDialog(this) {
            val failure = runCatching {
                withContext(Dispatchers.IO) {
                    whenHasBackground {
                        draftUri?.let { uri ->
                            if (it.videoLoop) {
                                srcImageFile = org.fcitx.fcitx5.android.data.theme.SharedVideoSource.store(
                                    checkNotNull(stagedPhoto), checkNotNull(croppedImageFile.parentFile))
                            } else {
                                if (org.fcitx.fcitx5.android.data.theme.SharedVideoSource.shared(srcImageFile.name))
                                    srcImageFile = File(croppedImageFile.parentFile, theme.name + "-src")
                                pendingSrcImageFile = srcImageFile
                                writeAtomically(srcImageFile) { output ->
                                    checkNotNull(contentResolver.openInputStream(uri)).use { input -> input.copyTo(output) }
                                }
                            }
                            theme = theme.copy(
                                backgroundImage = it.copy(
                                    srcFilePath = srcImageFile.absolutePath
                                )
                            )
                        }
                        if (Build.VERSION.SDK_INT >= 28 && it.videoLoop && srcImageFile.isFile) {
                            croppedBitmap = ThemeVideoImporter.poster(srcImageFile, croppedBitmap.width,
                                croppedBitmap.height, it.videoStartMs).first
                            cropChanged = true
                        }
                        if (newCreated || cropChanged) {
                            writeAtomically(croppedImageFile) { output ->
                                check(croppedBitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                            }
                        }
                    }
                }
            }.exceptionOrNull()
            if (failure != null) {
                applying = false
                cleanupNewThemeFiles()
                toast(failure)
                return@withLoadingDialog
            }
            var newTheme = theme
            whenHasBackground {
                newTheme = theme.copy(
                    backgroundImage = it.copy(
                        cropRect = cropRect,
                        cropRotation = cropRotation
                    )
                )
            }
            // M-56 automation seam: apply directly when the editor was started by the review
            // harness instead of ThemeListFragment. Release builds never take this path.
            if (BuildConfig.DEBUG && intent?.getBooleanExtra(EXTRA_DEBUG_APPLY, false) == true) {
                val applyFailure = runCatching {
                    ThemeManager.saveTheme(newTheme)
                    ThemeManager.setNormalModeTheme(newTheme)
                }.exceptionOrNull()
                if (applyFailure != null) {
                    applying = false
                    cleanupNewThemeFiles()
                    toast(applyFailure)
                    return@withLoadingDialog
                }
            }
            if (styleDraft != KeycapStyle.read(this@CustomThemeActivity, newTheme.name)) {
                styleDraft.save(this@CustomThemeActivity, newTheme.name)
                ThemeManager.refreshAppearanceFont()
            }
            persisted = true
            setResult(
                RESULT_OK,
                Intent().putExtra(
                    RESULT,
                    if (newCreated) BackgroundResult.Created(newTheme)
                    else BackgroundResult.Updated(newTheme)
                )
            )
            finish()
        }
    }

    /**
     * Write to a sibling temp file first, then replace. A full disk or a failed encode leaves the
     * previous image usable instead of truncating it.
     */
    private fun writeAtomically(dest: File, writer: (java.io.OutputStream) -> Unit) {
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        try {
            tmp.outputStream().use(writer)
            if (!tmp.renameTo(dest)) error("cannot commit ${dest.name}")
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    override fun onDestroy() {
        backgroundStates.stagedPhoto?.delete()
        if (isFinishing && !persisted) cleanupNewThemeFiles()
        super.onDestroy()
    }

    private fun delete() {
        setResult(
            RESULT_OK,
            Intent().apply {
                putExtra(RESULT, BackgroundResult.Deleted(theme.name))
            }
        )
        finish()
    }

    private fun promptDelete() {
        materialDialogBuilder(this)
            .setTitle(R.string.delete_theme)
            .setMessage(getString(R.string.delete_theme_msg, ThemeLabels.custom(this, theme)))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                delete()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (!newCreated && ThemeManager.getAllThemes().any { it is Theme.Custom && it.name == theme.name }) {
            val iconTint = color(R.color.red_400)
            menu.item(R.string.delete, R.drawable.ic_baseline_delete_24, iconTint, true) {
                promptDelete()
            }
        }
        val iconTint = styledColor(android.R.attr.colorControlNormal)
        menu.item(R.string.save, R.drawable.ic_baseline_check_24, iconTint, true) {
            done()
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem) = when (item.itemId) {
        android.R.id.home -> {
            cancel()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    companion object {
        const val RESULT = "result"
        const val ORIGIN_THEME = "origin_theme"
        const val EXTRA_DEBUG_SOURCE = "m56_debug_source"
        const val EXTRA_DEBUG_APPLY = "m56_debug_apply"
        private const val TAG = "SeeseaM56"
    }
}
