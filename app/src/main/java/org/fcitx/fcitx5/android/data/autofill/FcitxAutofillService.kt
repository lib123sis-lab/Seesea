// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2024 Fcitx5 for Android Contributors

package org.fcitx.fcitx5.android.data.autofill

import android.app.assist.AssistStructure.ViewNode
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import org.fcitx.fcitx5.android.R
import android.Manifest
import android.content.pm.PackageManager
import android.provider.ContactsContract
import java.util.concurrent.Executors

/**
 * G8：最小可验证的自动填充服务。
 *
 * 只提供两类值：通讯录里的电话号码与邮箱地址，单次最多
 * [AutofillPolicy.MAX_DATASETS] 条；密码、验证码、银行卡等字段在
 * [AutofillPolicy.classify] 里就被判为 BLOCKED，永远不会出现在数据集里。
 *
 * 隐私约定：
 * - 没有 `READ_CONTACTS` 时静默 `onSuccess(null)`，不弹权限请求（Autofill 场景不允许弹）；
 * - 请求里没有可填字段时立刻 `onSuccess(null)`，不构建任何 UI；
 * - 数据集标签只有「联系人 N」，姓名与号码都不进 label；
 * - 通讯录读取放在后台线程，读到的值只存在本次请求的内存里，不写盘、不上传。
 *
 * 系统层面需要用户在「设置 → 自动填充服务」里选中本服务后才会被调用。
 */
@RequiresApi(Build.VERSION_CODES.O)
class FcitxAutofillService : AutofillService() {

    /** 通讯录读取与回包都放到后台线程，避免阻塞 Autofill 的主线程回调。 */
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "fcitx-autofill")
    }

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback,
    ) {
        val fields = collectFields(request)
        val targets = AutofillPolicy.targets(fields.map { it.second })
        // 1) 没有电话/邮箱字段：立刻结束，不弹任何 UI。
        if (targets.isEmpty()) {
            callback.onSuccess(null)
            return
        }
        // 2) 没有通讯录权限：静默放弃，绝不在 Autofill 流程里申请权限。
        val appContext = applicationContext
        if (appContext.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            callback.onSuccess(null)
            return
        }
        if (cancellationSignal.isCanceled) return
        try {
            worker.execute {
                respond(appContext, fields, targets, callback)
            }
        } catch (t: Throwable) {
            // 服务正在销毁、线程池已关闭时不能让系统 Autofill 崩掉。
            callback.onSuccess(null)
        }
    }

    // Called only for an OS fill request, off the IME thread. No name, index or cross-request cache.
    private fun readValues(context: android.content.Context): Pair<List<String>, List<String>> {
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
        val email = ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE
        val phones = linkedSetOf<String>()
        val emails = linkedSetOf<String>()
        val mime = ContactsContract.Data.MIMETYPE
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(mime, ContactsContract.Data.DATA1),
            "$mime IN (?, ?)", arrayOf(phone, email), null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val value = cursor.getString(1)?.trim().orEmpty()
                if (value.isEmpty()) continue
                when (cursor.getString(0)) {
                    phone -> phones.add(value)
                    email -> emails.add(value)
                }
            }
        }
        return phones.toList() to emails.toList()
    }

    private fun respond(
        appContext: android.content.Context,
        fields: List<Pair<AutofillId, AutofillPolicy.FieldSignal>>,
        targets: List<AutofillPolicy.Target>,
        callback: FillCallback,
    ) {
        try {
            val (phones, emails) = readValues(appContext)
            val offers = AutofillPolicy.offers(
                targets = targets,
                phones = phones,
                emails = emails,
                hasPermission = true,
            )
            if (offers.isEmpty()) {
                callback.onSuccess(null)
                return
            }
            val datasets = offers.mapIndexedNotNull { index, offer ->
                buildDataset(fields, targets, offer, index + 1)
            }
            if (datasets.isEmpty()) {
                callback.onSuccess(null)
            } else {
                val response = FillResponse.Builder()
                datasets.forEach { response.addDataset(it) }
                callback.onSuccess(response.build())
            }
        } catch (t: Throwable) {
            // 联系人库异常、RemoteViews 受限等都不能让系统 Autofill 崩掉。
            callback.onSuccess(null)
        }
    }

    private fun buildDataset(
        fields: List<Pair<AutofillId, AutofillPolicy.FieldSignal>>,
        targets: List<AutofillPolicy.Target>,
        offer: AutofillPolicy.Offer,
        ordinal: Int,
    ): Dataset? {
        val presentation = RemoteViews(packageName, R.layout.autofill_dataset_item).apply {
            setTextViewText(R.id.autofill_dataset_label, AutofillPolicy.labelFor(ordinal))
        }
        val builder = Dataset.Builder(presentation)
        var filled = false
        for (target in targets) {
            val value = when (target.kind) {
                AutofillPolicy.FieldKind.PHONE -> offer.phone
                AutofillPolicy.FieldKind.EMAIL -> offer.email
                else -> null
            } ?: continue
            val id = fields.getOrNull(target.nodeIndex)?.first ?: continue
            builder.setValue(id, AutofillValue.forText(value))
            filled = true
        }
        // build() 要求至少一个字段，否则直接丢弃这条数据集。
        return if (filled) builder.build() else null
    }

    /** 按文档顺序展开 AssistStructure，保留每个节点的 AutofillId 与字段指纹。 */
    private fun collectFields(
        request: FillRequest,
    ): List<Pair<AutofillId, AutofillPolicy.FieldSignal>> {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return emptyList()
        val out = ArrayList<Pair<AutofillId, AutofillPolicy.FieldSignal>>()
        for (index in 0 until structure.windowNodeCount) {
            walk(structure.getWindowNodeAt(index).rootViewNode, out)
        }
        return out
    }

    private fun walk(
        node: ViewNode?,
        out: MutableList<Pair<AutofillId, AutofillPolicy.FieldSignal>>,
    ) {
        if (node == null) return
        val id = node.autofillId
        if (id != null) {
            out += id to AutofillPolicy.FieldSignal(
                hints = node.autofillHints?.toList(),
                inputType = node.inputType,
                isTextField = node.autofillType == View.AUTOFILL_TYPE_TEXT,
            )
        }
        for (index in 0 until node.childCount) {
            walk(node.getChildAt(index), out)
        }
    }

    /**
     * 本服务只“供数”不“收数”：用户在本服务填过的内容一律不保存，
     * 所以这里什么都不做（SaveCallback 不要求必须回调）。
     */
    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        // no-op：不落盘、不上传、不学习用户填过什么。
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}
