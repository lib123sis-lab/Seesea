/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import android.view.Menu
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.graphics.drawable.DrawerArrowDrawable
import androidx.appcompat.widget.Toolbar
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import com.canhub.cropper.CropImageOptions
import com.canhub.cropper.CropImageView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.IgnoredOnParcel
import kotlinx.parcelize.Parcelize
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.utils.item
import org.fcitx.fcitx5.android.utils.parcelable
import org.fcitx.fcitx5.android.utils.subMenu
import org.fcitx.fcitx5.android.utils.toast
import splitties.dimensions.dp
import splitties.resources.styledColor
import splitties.views.backgroundColor
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.topPadding
import java.io.File

class CropImageActivity : AppCompatActivity(), CropImageView.OnCropImageCompleteListener {

    companion object {
        const val CROP_OPTIONS = "crop_options"
        const val CROP_RESULT = "crop_result"
    }

    sealed class CropOption() : Parcelable {
        abstract val width: Int
        abstract val height: Int

        @Parcelize
        data class New(
            override val width: Int,
            override val height: Int,
            val candidateBar: Boolean = false
        ) : CropOption()

        @Parcelize
        data class Edit(
            override val width: Int,
            override val height: Int,
            val sourceUri: Uri,
            val initialRect: Rect? = null,
            val initialRotation: Int = 0
        ) : CropOption()
    }

    sealed class CropResult : Parcelable {
        @Parcelize
        data object Fail : CropResult()

        @Parcelize
        data class Success(
            val rect: Rect,
            val rotation: Int,
            val file: File,
            val srcUri: Uri,
            val stagedPhoto: File? = null
        ) : CropResult() {
            @IgnoredOnParcel
            private var _bitmap: Bitmap? = null
            val bitmap: Bitmap
                get() {
                    _bitmap?.let { return it }
                    return BitmapFactory.decodeFile(file.path).also {
                        _bitmap = it
                        file.delete()
                    }
                }
        }
    }

    class CropContract : ActivityResultContract<CropOption, CropResult>() {
        override fun createIntent(context: Context, input: CropOption): Intent {
            return Intent(context, CropImageActivity::class.java).putExtra(CROP_OPTIONS, input)
        }

        override fun parseResult(resultCode: Int, intent: Intent?): CropResult {
            val result = intent?.parcelable<CropResult.Success>(CROP_RESULT)
            if (resultCode != RESULT_OK || result == null) {
                return CropResult.Fail
            }
            return result
        }
    }

    private lateinit var cropOption: CropOption

    private lateinit var root: ConstraintLayout
    private lateinit var toolbar: Toolbar
    private lateinit var cropView: CropImageView
    private lateinit var barFrame: CandidatePhotoFrame

    private val isBar get() = (cropOption as? CropOption.New)?.candidateBar == true

    private fun getDefaultCropImageOptions() = CropImageOptions(
        // CropImageView
        snapRadius = 0f,
        guidelines = CropImageView.Guidelines.ON_TOUCH,
        showProgressBar = true,
        progressBarColor = styledColor(android.R.attr.colorAccent),
        // CropOverlayView
        borderLineThickness = dp(1f),
        borderCornerOffset = 0f,
    ).apply {
        multiTouchEnabled = true
    }

    private var selectedImageUri: Uri? = null

    private val launcher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) {
            setResult(RESULT_CANCELED)
            finish()
        } else {
            selectedImageUri = uri
            if (isBar) loadBarImage(uri, null) else cropView.setImageUriAsync(uri)
        }
    }

    private lateinit var tempOutFile: File

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cropOption = intent.parcelable<CropOption>(CROP_OPTIONS) ?: CropOption.New(1, 1)
        enableEdgeToEdge()
        setupRootView()
        setContentView(root)
        selectedImageUri = savedInstanceState?.getString("selected_image")?.let(Uri::parse)
        if (isBar && savedInstanceState != null) {
            selectedImageUri?.let { loadBarImage(it, savedInstanceState.getFloatArray("bar_position")) }
        } else setupCropView(cropOption, savedInstanceState != null)
        onBackPressedDispatcher.addCallback {
            setResult(RESULT_CANCELED)
            finish()
        }
        toolbar.setNavigationOnClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        selectedImageUri?.let { outState.putString("selected_image", it.toString()) }
        if (isBar) outState.putFloatArray("bar_position", barFrame.position())
        super.onSaveInstanceState(outState)
    }

    private fun setupRootView() {
        toolbar = view(::Toolbar) {
            backgroundColor = styledColor(android.R.attr.colorBackground)
            elevation = 0f
            navigationIcon = DrawerArrowDrawable(context).apply { progress = 1f }
            title = getString(if (isBar) R.string.candidate_photo_title else R.string.photo_new)
            setupToolbarMenu(menu)
        }
        if (isBar) {
            barFrame = CandidatePhotoFrame(this).apply { id = R.id.candidate_image_crop }
        } else cropView = CropImageView(this).apply {
            setOnCropImageCompleteListener(this@CropImageActivity)
            setImageCropOptions(getDefaultCropImageOptions())
            id = R.id.candidate_image_crop
            if (cropOption is CropOption.New) {
                setOnSetImageUriCompleteListener { _, _, error ->
                    if (error != null) {
                        toast(error)
                        finish()
                    }
                }
            }
        }
        val hint = android.widget.TextView(this).apply {
            id = android.view.View.generateViewId()
            setText(if (isBar) R.string.candidate_photo_hint else R.string.photo_hint)
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }
        root = constraintLayout {
            add(toolbar, lParams(matchParent, wrapContent) {
                topOfParent()
                centerHorizontally()
            })
            add(hint, lParams(matchParent, wrapContent) {
                below(toolbar)
                centerHorizontally()
            })
            add(if (isBar) barFrame else cropView, lParams(matchParent) {
                below(hint)
                centerHorizontally()
                bottomOfParent()
            })
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, windowInsets ->
            val statusBars = windowInsets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars())
            root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                leftMargin = navBars.left
                rightMargin = navBars.right
                bottomMargin = navBars.bottom
            }
            toolbar.topPadding = statusBars.top
            windowInsets
        }
    }

    private fun setupToolbarMenu(menu: Menu) {
        val iconTint = styledColor(android.R.attr.colorControlNormal)
        menu.item(R.string.rotate, R.drawable.ic_baseline_rotate_right_24, iconTint, true) {
            if (isBar) {
                if (barFrame.isEnabled) barFrame.rotate()
            } else cropView.rotateImage(90)
        }
        if (!isBar) menu.subMenu(R.string.flip, R.drawable.ic_baseline_flip_24, iconTint, true) {
            item(R.string.flip_vertically) {
                cropView.flipImageVertically()
            }
            item(R.string.flip_horizontally) {
                cropView.flipImageHorizontally()
            }
        }
        menu.item(if (isBar) R.string.done else R.string.photo_next, R.drawable.ic_baseline_check_24, iconTint, true) {
            onCropImage()
        }
    }

    private fun setupCropView(option: CropOption, restoring: Boolean) {
        if (!isBar) cropView.setAspectRatio(option.width, option.height)
        when (option) {
            is CropOption.New -> {
                if (!restoring) launcher.launch("image/*")
                // The view restores its URI, rotation and selection automatically.
            }
            is CropOption.Edit -> {
                cropView.setOnSetImageUriCompleteListener { view, uri, e ->
                    if (e != null) { toast(e); finish(); return@setOnSetImageUriCompleteListener }
                    view.cropRect = option.initialRect
                    view.rotatedDegrees = option.initialRotation
                }
                cropView.setImageUriAsync(option.sourceUri)
            }
        }
    }

    private fun loadBarImage(uri: Uri, position: FloatArray?) {
        barFrame.restorePosition(position)
        lifecycleScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) { CandidatePhotoFrame.decode(applicationContext, uri) }
                barFrame.bind(bitmap)
            } catch (e: java.util.concurrent.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e)
                finish()
            }
        }
    }

    private fun saveBarImage() {
        val uri = selectedImageUri ?: return
        if (!barFrame.isEnabled) return
        val snapshot = barFrame.snapshot() ?: return
        barFrame.isEnabled = false
        lifecycleScope.launch {
            var staged: File? = null
            var delivered = false
            try {
                val file = withContext(Dispatchers.IO) {
                    File.createTempFile("candidate-photo-", ".png", cacheDir).also { out ->
                        staged = out
                        out.outputStream().use { check(snapshot.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    }
                }
                if (!isFinishing && !isDestroyed) {
                    val result = CropResult.Success(Rect(0, 0, snapshot.width, snapshot.height), 0, file, uri)
                    setResult(RESULT_OK, Intent().putExtra(CROP_RESULT, result))
                    delivered = true
                    finish()
                }
            } catch (e: java.util.concurrent.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e)
                barFrame.isEnabled = true
            } finally {
                snapshot.recycle()
                if (!delivered) staged?.delete()
            }
        }
    }

    private fun onCropImage() {
        if (isBar) return saveBarImage()
        if (cropView.cropRect == null || (cropOption is CropOption.New && selectedImageUri == null)) return
        if (::tempOutFile.isInitialized) return
        tempOutFile = File.createTempFile("cropped", ".png", cacheDir)
        cropView.croppedImageAsync(
            saveCompressFormat = Bitmap.CompressFormat.PNG,
            reqWidth = cropOption.width,
            reqHeight = cropOption.height,
            options = CropImageView.RequestSizeOptions.RESIZE_INSIDE,
            customOutputUri = Uri.fromFile(tempOutFile)
        )
    }

    override fun onCropImageComplete(view: CropImageView, result: CropImageView.CropResult) {
        if (!result.isSuccessful || isFinishing || isDestroyed) {
            tempOutFile.delete()
            result.error?.let { toast(it) }
            finish()
            return
        }
        // The picker grant belongs to this activity and can expire as soon as it finishes.
        // Stream only new theme photos. Reframing reuses the existing private source.
        lifecycleScope.launch {
            var staged: File? = null
            var delivered = false
            try {
                val source = (cropOption as? CropOption.Edit)?.sourceUri ?: checkNotNull(selectedImageUri)
                if (!isBar && cropOption is CropOption.New) {
                    withContext(Dispatchers.IO) {
                        val suffix = contentResolver.getType(source)?.let {
                            android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(it)
                        } ?: "img"
                        val file = File.createTempFile("theme-photo-", ".$suffix", cacheDir)
                        staged = file
                        checkNotNull(contentResolver.openInputStream(source)).use { input ->
                            file.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                }
                if (!isFinishing && !isDestroyed) {
                    val success = CropResult.Success(checkNotNull(result.cropRect), result.rotation,
                        tempOutFile, staged?.let { Uri.fromFile(it) } ?: source, staged)
                    setResult(RESULT_OK, Intent().putExtra(CROP_RESULT, success))
                    delivered = true
                }
            } catch (e: java.util.concurrent.CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e)
                setResult(RESULT_CANCELED)
            } finally {
                if (!delivered) {
                    staged?.delete()
                    tempOutFile.delete()
                }
                finish()
            }
        }
    }
}
