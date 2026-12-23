/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.modes

/**
 * M-70 / §23 编辑器状态契约。
 *
 * 一个异步请求在发起时固定 `editorSession + compositionRevision + layoutMode`；返回时三者
 * 必须仍与现场一致，才允许改编辑器、切引擎或重放暂存。只比较会话号不够：同一编辑器里
 * 改布局、改组合都会让旧回调过期。
 */
internal data class EditorSnapshot(
    val editorSession: Long,
    val compositionRevision: Long,
    val layoutMode: String,
)

/** 请求来自哪个界面；同一界面的新请求会让旧请求失效。 */
internal enum class EditorSurface {
    KEYBOARD, PICKER, VOICE, CALCULATOR, HANDWRITING_CONFIRMATION
}

internal data class EditorRequest(
    val surface: EditorSurface,
    val requestId: Long,
    val snapshot: EditorSnapshot,
)

/**
 * 编辑器契约的单一实现：
 * - [begin] 记录发起时的 session/revision/layout，并让同一界面的旧请求失效；
 * - [isCurrent] 返回时必须三项都仍匹配，任何一项过期就丢弃；
 * - [commitOnce] 保证一次请求最多提交一笔，延时重放不得重复提交。
 */
internal class EditorStateContract(
    private val editorSession: () -> Long,
    private val compositionRevision: () -> Long,
    private val layoutMode: () -> String,
) {
    private var nextRequestId = 0L
    private var committedRequestId = -1L
    private val latestBySurface = mutableMapOf<EditorSurface, Long>()

    fun snapshot(): EditorSnapshot =
        EditorSnapshot(editorSession(), compositionRevision(), layoutMode())

    fun begin(surface: EditorSurface): EditorRequest {
        val request = EditorRequest(surface, ++nextRequestId, snapshot())
        latestBySurface[surface] = request.requestId
        return request
    }

    fun isCurrent(request: EditorRequest): Boolean {
        if (latestBySurface[request.surface] != request.requestId) return false
        val now = snapshot()
        return request.snapshot == now
    }

    /**
     * 延时重放只要求仍在同一编辑器、同一布局；revision 可能因为本工具自己的提交而变化。
     * 用于计算器类「先提交结果、再恢复原文」的既有路径。
     */
    fun stillSameEditor(snapshot: EditorSnapshot): Boolean =
        snapshot.editorSession == editorSession() && snapshot.layoutMode == layoutMode()

    /** 返回 false 表示请求已过期或这次编辑已经提交过，调用方不得再动编辑器。 */
    suspend fun commitOnce(request: EditorRequest, commit: suspend () -> Unit): Boolean {
        if (!isCurrent(request) || committedRequestId == request.requestId) return false
        committedRequestId = request.requestId
        commit()
        return true
    }

    /** 过期原因，仅用于日志与实机取证。 */
    fun staleReason(request: EditorRequest): String {
        if (latestBySurface[request.surface] != request.requestId) return "superseded"
        val now = snapshot()
        return when {
            request.snapshot.editorSession != now.editorSession -> "session"
            request.snapshot.compositionRevision != now.compositionRevision -> "revision"
            request.snapshot.layoutMode != now.layoutMode -> "layout"
            else -> "current"
        }
    }
}
