/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.undo

/**
 * 纯 JVM 的「撤销/重做」栈，只保存「应用前 / 应用后」成对快照。
 *
 * 语义刻意做得很窄：
 * - 一次 [push] 就是一次可撤销的用户操作，[before] 与 [after] 必须成对给出；
 * - 超过 [capacity] 时丢弃最老的一对，保证栈不会无限增长；
 * - [undo] 只在 `current` 仍等于栈顶的「应用后」快照时生效，状态已被别处改过就返回 `null`，
 *   避免把过期快照盖回用户正在编辑的内容。
 *
 * 不依赖任何 Android 类，可直接在 `testDebugUnitTest` 里测。
 */
class UndoStack<T>(private val capacity: Int = 20) {

    private class Pair<T>(val before: T, val after: T)

    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val undoStack = ArrayList<Pair<T>>()
    private val redoStack = ArrayList<Pair<T>>()

    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val canRedo: Boolean
        get() = redoStack.isNotEmpty()

    /** 撤销层的深度，供 UI 决定是否显示「撤销」。 */
    val undoCount: Int
        get() = undoStack.size

    /** 记录一次操作；[before] 与 [after] 相同（或容量非法）时返回 `false`，不入栈。 */
    fun push(before: T, after: T): Boolean {
        if (before == after) return false
        undoStack.add(Pair(before, after))
        while (undoStack.size > capacity) undoStack.removeAt(0)
        // 新的操作让原来的重做分支失效。
        redoStack.clear()
        return true
    }

    /**
     * 反悔一步：返回应当恢复的「应用前」快照，`null` 表示没有可撤销的操作
     * （或 [current] 已经不是栈顶的「应用后」快照）。
     */
    fun undo(current: T): T? {
        val top = undoStack.lastOrNull() ?: return null
        if (top.after != current) return null
        undoStack.removeAt(undoStack.size - 1)
        redoStack.add(top)
        return top.before
    }

    /** Inspect the target before persisting; this does not move either stack. */
    fun peekUndo(current: T): T? = undoStack.lastOrNull()?.takeIf { it.after == current }?.before

    /** Inspect the target before persisting; this does not move either stack. */
    fun peekRedo(current: T): T? = redoStack.lastOrNull()?.takeIf { it.before == current }?.after
    /** 重做一步：返回应当再次应用的「应用后」快照，`null` 表示没有可重做的操作。 */
    fun redo(current: T): T? {
        val top = redoStack.lastOrNull() ?: return null
        if (top.before != current) return null
        redoStack.removeAt(redoStack.size - 1)
        undoStack.add(top)
        while (undoStack.size > capacity) undoStack.removeAt(0)
        return top.after
    }

    /** 清空两层栈，例如底层数据已经被真正删除、快照不再可用时。 */
    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}
