// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.ui.main.settings

import android.text.format.Formatter
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.InputToolPreferences
import org.fcitx.fcitx5.android.input.handwriting.HandwritingEvalDialog
import org.fcitx.fcitx5.android.input.handwriting.OfflineRecognition
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingDownloadRecovery
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingModelItem
import org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingModelStore
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.common.glassDialogBuilder

/**
 * Handwriting model management. Mirrors the voice page: one switch, one model row that opens
 * the dictionary-style action sheet (download / re-download / remove) with a progress dialog,
 * and a network hint at the bottom.
 */
class HandwritingModelsFragment:PaddingPreferenceFragment() {
    override val compactPreferenceRows=true
    private var toggle:SwitchPreferenceCompat?=null
    private var onKeyboard: SwitchPreferenceCompat? = null
    private var model:Preference?=null
    private var job:Job?=null
    private var generation=0L
    private var evalToolbar:Toolbar?=null
    private val evalEntry=View.OnLongClickListener {
        runCatching { HandwritingEvalDialog(requireContext()).show() }
        true
    }
    private fun text(id:Int,vararg args:Any):String=requireContext().getString(id,*args)
    private fun size(bytes:Long)=Formatter.formatFileSize(requireContext(),bytes)
    private fun enabledNow()=InputToolPreferences.enabled(requireContext(),InputToolPreferences.Tool.HANDWRITING)
    /** The model row only makes sense while handwriting recognition is enabled, so hide it here. */
    private fun updateDependentRows(enabled:Boolean) {
        onKeyboard?.isVisible = enabled
        model?.isVisible=enabled
    }
    override fun onCreatePreferences(savedInstanceState:android.os.Bundle?,rootKey:String?) {
        toggle=null;model=null
        preferenceScreen=preferenceManager.createPreferenceScreen(requireContext())
        val category=ResourceModelPreferences.category(requireContext(),text(R.string.i18n_models_hw_category))
        preferenceScreen.addPreference(category)
        val switch=ResourceModelPreferences.toggle(requireContext(),text(R.string.i18n_models_hw_enable)).apply {
            isChecked=enabledNow()
            setOnPreferenceChangeListener { _,value ->
                try {
                    val on=value as Boolean
                    InputToolPreferences.setEnabled(requireContext().applicationContext,InputToolPreferences.Tool.HANDWRITING,on)
                    if (!on) runCatching { OfflineRecognition.releaseNow() }
                    updateDependentRows(on)
                    if (on) refresh()
                    true
                } catch (_:Exception) { false }
            }
        }
        category.addPreference(switch);toggle=switch
        onKeyboard = ResourceModelPreferences.toggle(requireContext(), text(R.string.keyboard_handwriting_open)).apply {
            summary = text(R.string.keyboard_handwriting_mode_summary)
            isChecked = InputToolPreferences.handwritingOnKeyboard(requireContext())
            setOnPreferenceChangeListener { _, value ->
                InputToolPreferences.setHandwritingOnKeyboard(requireContext(), value as Boolean)
                true
            }
            category.addPreference(this)
        }
        val row=ResourceModelPreferences.action(requireContext(),text(R.string.i18n_models_hw_model),"").apply {
            key="handwriting-model"
            setOnPreferenceClickListener { openModel();true }
        }
        category.addPreference(row);model=row
        updateDependentRows(enabledNow())
    }
    override fun onResume() {
        super.onResume()
        if (job?.isActive==true) return
        toggle?.isChecked=enabledNow()
        updateDependentRows(enabledNow())
        refresh()
        if (BuildConfig.DEBUG) {
            evalToolbar=requireActivity().findViewById<Toolbar>(R.id.toolbar)?.also {
                it.setOnLongClickListener(evalEntry)
            }
        }
    }
    override fun onPause() {
        evalToolbar?.setOnLongClickListener(null)
        evalToolbar=null
        super.onPause()
    }
    private fun refresh() {
        val token=generation
        val app=requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val line=try {
                withContext(Dispatchers.IO) {
                    val state=HandwritingModelStore.status(app, job?.isActive==true)
                    when (state.item) {
                        HandwritingModelItem.DOWNLOADING -> text(R.string.i18n_models_hw_downloading)
                        HandwritingModelItem.READY -> text(R.string.i18n_models_hw_model_ready)
                        HandwritingModelItem.BUNDLED -> text(R.string.i18n_models_hw_model_bundled)
                        HandwritingModelItem.FAILED -> state.lastFailure
                            ?.let { text(R.string.i18n_models_hw_model_failed_retry, it) }
                            ?: text(R.string.i18n_models_hw_model_absent)
                        HandwritingModelItem.ABSENT -> text(R.string.i18n_models_hw_model_absent)
                    }
                }
            } catch (_:Exception) { return@launch }
            if (token==generation) model?.summary=line
        }
    }
    private fun openModel() {
        val app=requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val installed=runCatching { withContext(Dispatchers.IO) { HandwritingModelStore.installed(app) } }.getOrDefault(false)
            if (!isAdded || view==null) return@launch
            // 未下载时入口直接进入下载确认，少一步「先开操作表再点下载」；内置模型同样可下载更新。
            if (!installed) { confirmDownload(); return@launch }
            val status=text(R.string.i18n_models_hw_model_ready)
            val actions=mutableListOf<Pair<String,String>>()
            actions+=text(if (installed) R.string.i18n_models_hw_redownload else R.string.i18n_models_hw_download_confirm) to "download"
            if (installed) actions+=text(R.string.i18n_models_hw_delete_confirm) to "delete"
            val content=DictionaryBulkDialog.resourceActionsContent(requireContext(),status,actions.map { it.first })
            val buttons=actions.mapIndexed { index,(_,action) -> (content.getChildAt(index+1) as MaterialButton) to action }
            val dialog=glassDialogBuilder(requireContext()).setTitle(text(R.string.i18n_models_hw_model))
                .setView(ScrollView(requireContext()).apply { addView(content) })
                .setNegativeButton(R.string.i18n_models_cancel,null).show()
            buttons.forEach { (button,action) ->
                button.setOnClickListener {
                    dialog.dismiss()
                    if (action=="download") confirmDownload() else confirmDelete()
                }
            }
        }
    }
    private fun confirmDownload() {
        val app=requireContext().applicationContext
        glassDialogBuilder(requireContext())
            .setTitle(R.string.i18n_models_hw_download_title)
            .setMessage(text(R.string.i18n_models_hw_download_message,size(runCatching { HandwritingModelStore.archiveBytes(app) }.getOrDefault(0L))))
            .setNegativeButton(R.string.i18n_models_cancel,null)
            .setPositiveButton(R.string.i18n_models_hw_download_confirm) { _,_ ->operate(false) }
            .show()
    }
    private fun confirmDelete() {
        // 内置模型仍在 APK 里时，删除下载不会让手写失效，提示语要如实说明。
        val kept=runCatching { HandwritingModelStore.bundled(requireContext().applicationContext) }.getOrDefault(false)
        glassDialogBuilder(requireContext())
            .setTitle(R.string.i18n_models_hw_delete_title)
            .setMessage(if (kept) R.string.i18n_models_hw_delete_message_bundled else R.string.i18n_models_hw_delete_message)
            .setNegativeButton(R.string.i18n_models_cancel,null)
            .setPositiveButton(R.string.i18n_models_hw_delete_confirm) { _,_ ->operate(true) }
            .show()
    }
    /** 下载失败统一弹窗：写明分类原因，并提供「重试下载」；删除失败不提供重试。 */
    private fun showDownloadFailure(reason:String,retry:(()->Unit)?) {
        val builder=glassDialogBuilder(requireContext())
            .setTitle(R.string.i18n_models_hw_download_failed)
            .setMessage(reason)
        if (retry!=null) builder.setNeutralButton(R.string.i18n_dict_retry_download) { _,_ -> retry() }
        builder.setPositiveButton(R.string.i18n_models_cancel,null).show()
    }
    /** Same shape as the voice page: progress dialog with a cancel button, result in a dialog. */
    private fun operate(delete:Boolean) {
        if (job?.isActive==true) return
        val app=requireContext().applicationContext
        val token=generation
        toggle?.isEnabled=false
        model?.isEnabled=false
        model?.summary=text(if (delete) R.string.i18n_models_hw_deleting else R.string.i18n_models_hw_downloading)
        val label=TextView(requireContext()).apply {
            text=requireContext().getString(if (delete) R.string.i18n_models_hw_deleting else R.string.i18n_models_hw_downloading)
        }
        val panel=LinearLayout(requireContext()).apply {
            orientation=LinearLayout.VERTICAL
            val inset=(24*resources.displayMetrics.density).toInt()
            setPadding(inset,inset,inset,inset)
            addView(label)
            if (!delete) addView(ProgressBar(requireContext()))
        }
        val dialog=glassDialogBuilder(requireContext())
            .setTitle(text(R.string.i18n_models_hw_model))
            .setView(panel)
            .setNegativeButton(R.string.i18n_models_cancel) { _,_ ->job?.cancel() }
            .setOnCancelListener { job?.cancel() }
            .show()
        job=viewLifecycleOwner.lifecycleScope.launch {
            var failure:String?=null
            try {
                withContext(Dispatchers.IO) {
                    val coroutine=currentCoroutineContext()
                    if (delete) {
                        OfflineRecognition.releaseNow()
                        HandwritingModelStore.delete(app)
                    } else {
                        HandwritingModelStore.download(app) { done,total ->
                            coroutine.ensureActive()
                            launch(Dispatchers.Main) {
                                if (token==generation && total>0) label.text=app.getString(R.string.i18n_models_hw_download_progress,done*100/total)
                            }
                        }
                        HandwritingDownloadRecovery.clearFailure(app)
                        OfflineRecognition.releaseNow()
                    }
                }
            } catch (error:CancellationException) { throw error }
            catch (error:Exception) {
                // 记录分类后的原因，行摘要与下次打开都能看到「上次失败：…，点按重试」。
                failure=DictionaryDownloadFailures.explain(app,error)
                HandwritingDownloadRecovery.recordFailure(app,failure!!)
            }
            finally {
                dialog.dismiss()
                if (token==generation) {
                    job=null
                    toggle?.isEnabled=true
                    model?.isEnabled=true
                    refresh()
                    failure?.let {
                        showDownloadFailure(it, retry = if (delete) null else ({ operate(false) }))
                    }
                }
            }
        }
    }
    override fun onDestroyView() {
        generation++
        job?.cancel()
        job=null
        super.onDestroyView()
    }
}
