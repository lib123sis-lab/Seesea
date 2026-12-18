// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: Copyright 2026 小企鹅输入法 contributors

package org.fcitx.fcitx5.android.ui.main.settings.widgets

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.system.exitProcess

/**
 * M-13 的可执行自检：不需要模拟器 UI，也不依赖 Android 框架。
 *
 * 运行方式（主机 JVM，classpath 见 review/auto/M-13/RESULT.md）：
 * ```
 * java -cp "<debug kotlin classes>;<kotlin-stdlib.jar>;<coroutines-core-jvm.jar>" \
 *     org.fcitx.fcitx5.android.ui.main.settings.widgets.SwitchWriteSelfCheckKt
 * ```
 *
 * 设备侧也可用 d8 打成小 dex 后经 `app_process` 运行，见本轮 RESULT。
 */
fun main() {
    val checks = listOf(
        ::successWritesOnceAndRefreshesEveryEntry,
        ::secondRequestWhileBusyIsDropped,
        ::asyncFailureRollsBackToPersistedTruth,
        ::commitBeforeActionFailureRestoresPreviousValue,
        ::refreshPullsExternalChangesIntoEveryEntry,
        ::unchangedRequestDoesNotWrite,
        ::entryAttachedWhileBusySeesPendingValue,
        ::failureTrustsStoreTruthAfterPartialWrite,
        ::cancellationRollsBackWithoutPersisting,
        ::hubSharesOneControllerPerKey,
        ::hubRefreshAllPullsExternalWrites,
    )
    var passed = 0
    checks.forEach { check ->
        try {
            check()
            passed++
            println("PASS ${check.name}")
        } catch (t: Throwable) {
            println("FAIL ${check.name}: ${t.message}")
            t.printStackTrace()
            exitProcess(1)
        }
    }
    println("SELF-CHECK PASS $passed/${checks.size}")
}

private fun successWritesOnceAndRefreshesEveryEntry() {
    val store = FakeStore(initial = true)
    val controller = SwitchWriteController("success", store)
    val first = RecordingEntry()
    val second = RecordingEntry()
    controller.attach(first)
    controller.attach(second)

    val outcome = runBlocking(Dispatchers.Unconfined) {
        controller.toggle(false) { /* async work succeeds */ }
    }

    check(outcome is SwitchOutcome.Committed) { "expected Committed, got $outcome" }
    check(!store.value) { "expected persisted false, got ${store.value}" }
    check(store.writes == 1) { "expected exactly one write, got ${store.writes}" }
    check(first.last?.checked == false) { "first entry not refreshed: ${first.last}" }
    check(second.last?.checked == false) { "second entry not refreshed: ${second.last}" }
    check(first.states.any { it.busy } && second.states.any { it.busy }) {
        "entries never saw the busy state"
    }
    check(first.last?.failure == null) { "success kept a failure on the entry" }
}

private fun secondRequestWhileBusyIsDropped() {
    val store = FakeStore(initial = true)
    val controller = SwitchWriteController("busy", store)
    val gate = CompletableDeferred<Unit>()
    val entry = RecordingEntry()
    controller.attach(entry)

    runBlocking(Dispatchers.Unconfined) {
        // Start undispatched so the first action is provably inside the mutex before the
        // second tap; this mirrors a UI where the first coroutine has already begun.
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            controller.toggle(false) { gate.await() }
        }
        check(controller.isBusy) { "first action did not start" }
        // A second tap must not queue another action or flip the state machine.
        val second = controller.toggle(true)
        check(second is SwitchOutcome.Busy) { "expected Busy, got $second" }
        gate.complete(Unit)
        check(first.await() is SwitchOutcome.Committed) { "first action did not commit" }
    }
    check(store.writes == 1) { "busy tap produced an extra write: ${store.writes}" }
    check(entry.last?.checked == false) { "final entry state is not the committed value" }
}

private fun asyncFailureRollsBackToPersistedTruth() {
    val store = FakeStore(initial = true)
    val controller = SwitchWriteController("failure", store)
    val entry = RecordingEntry()
    controller.attach(entry)

    val outcome = runBlocking(Dispatchers.Unconfined) {
        controller.toggle(false) { error("service refused to start") }
    }

    check(outcome is SwitchOutcome.Failed) { "expected Failed, got $outcome" }
    check(store.value) { "failed action changed the store to ${store.value}" }
    check(store.writes == 0) { "failed action wrote before succeeding: ${store.writes}" }
    check(entry.last?.checked == true) { "entry did not roll back to truth: ${entry.last}" }
    check(entry.last?.failure?.message == "service refused to start") {
        "entry lost the failure reason: ${entry.last?.failure}"
    }
    check(controller.state.checked) { "controller truth is not the persisted value" }
    check(!controller.isBusy) { "controller stayed busy after failure" }
}

private fun commitBeforeActionFailureRestoresPreviousValue() {
    val store = FakeStore(initial = false)
    val controller = SwitchWriteController("commit-first", store, commitBeforeAction = true)
    val entry = RecordingEntry()
    controller.attach(entry)

    val outcome = runBlocking(Dispatchers.Unconfined) {
        controller.toggle(true) { error("listener was not ready") }
    }

    check(outcome is SwitchOutcome.Failed) { "expected Failed, got $outcome" }
    check(!store.value) { "previous value was not restored: ${store.value}" }
    check(store.writes == 2) { "expected write + rollback write, got ${store.writes}" }
    check(entry.last?.checked == false) { "entry did not end on the restored value" }
}

private fun refreshPullsExternalChangesIntoEveryEntry() {
    val store = FakeStore(initial = false)
    val controller = SwitchWriteController("refresh", store)
    val first = RecordingEntry()
    val second = RecordingEntry()
    controller.attach(first)
    controller.attach(second)

    // Simulate the value being changed by a system page or a restored backup.
    store.value = true
    controller.refresh()

    check(controller.state.checked) { "controller did not re-read truth" }
    check(first.last?.checked == true) { "first entry not refreshed" }
    check(second.last?.checked == true) { "second entry not refreshed" }
    check(store.writes == 0) { "refresh wrote to the store" }
}

private fun unchangedRequestDoesNotWrite() {
    val store = FakeStore(initial = true)
    val controller = SwitchWriteController("unchanged", store)
    var actionRan = false

    val outcome = runBlocking(Dispatchers.Unconfined) {
        controller.toggle(true) { actionRan = true }
    }

    check(outcome is SwitchOutcome.Unchanged) { "expected Unchanged, got $outcome" }
    check(!actionRan) { "unchanged request ran the action" }
    check(store.writes == 0) { "unchanged request wrote to the store" }
}

private fun entryAttachedWhileBusySeesPendingValue() {
    val store = FakeStore(initial = true)
    val controller = SwitchWriteController("late-entry", store)
    val gate = CompletableDeferred<Unit>()
    controller.attach(RecordingEntry())

    runBlocking(Dispatchers.Unconfined) {
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            controller.toggle(false) { gate.await() }
        }
        check(controller.isBusy) { "first action did not start" }
        // A second entry (another settings page / home status slot) attaches mid-flight; it
        // must see the same optimistic value as the entries that were already registered.
        val late = RecordingEntry()
        controller.attach(late)
        check(late.last?.checked == false) { "late entry saw stale truth: ${late.last}" }
        check(late.last?.busy == true) { "late entry did not see busy: ${late.last}" }
        gate.complete(Unit)
        check(first.await() is SwitchOutcome.Committed) { "first action did not commit" }
    }
    check(store.writes == 1) { "expected exactly one write, got ${store.writes}" }
}

private fun failureTrustsStoreTruthAfterPartialWrite() {
    val store = FakeStore(initial = true)
    val controller = SwitchWriteController("partial-write", store)
    val entry = RecordingEntry()
    controller.attach(entry)

    // The action may have persisted something before failing (for example a service wrote its
    // own flag and then reported an error). Rollback must use the real store value, not blindly
    // restore the in-memory previous value.
    val outcome = runBlocking(Dispatchers.Unconfined) {
        controller.toggle(false) {
            store.value = false
            error("listener crashed after writing")
        }
    }

    check(outcome is SwitchOutcome.Failed) { "expected Failed, got $outcome" }
    check(!store.value) { "fixture expected the store to keep the partial write" }
    check(entry.last?.checked == false) { "entry ignored the real store truth: ${entry.last}" }
    check(controller.state.checked == false) { "controller ignored the real store truth" }
    check(entry.last?.failure?.message == "listener crashed after writing") {
        "entry lost the failure reason: ${entry.last?.failure}"
    }
}

private fun cancellationRollsBackWithoutPersisting() {
    val store = FakeStore(initial = true)
    val controller = SwitchWriteController("cancelled", store)
    val entry = RecordingEntry()
    controller.attach(entry)

    runBlocking(Dispatchers.Unconfined) {
        val job = async(start = CoroutineStart.UNDISPATCHED) {
            controller.toggle(false) { throw kotlinx.coroutines.CancellationException("page left") }
        }
        val result = runCatching { job.await() }
        check(result.exceptionOrNull() is kotlinx.coroutines.CancellationException) {
            "expected cancellation, got $result"
        }
    }

    check(store.value) { "cancelled action changed the store to ${store.value}" }
    check(store.writes == 0) { "cancelled action wrote before aborting: ${store.writes}" }
    check(entry.last?.checked == true) { "entry did not roll back after cancellation: ${entry.last}" }
    check(!controller.isBusy) { "controller stayed busy after cancellation" }
}

private fun hubSharesOneControllerPerKey() {
    SwitchWriteHub.clear()
    try {
        val first = SwitchWriteHub.controller("hub-same", FakeStore(initial = true))
        val second = SwitchWriteHub.controller("hub-same", FakeStore(initial = false))
        check(first === second) { "same key produced two controllers" }
        check(SwitchWriteHub.existing("hub-same") === first)
        check(first.state.checked) { "second store overwrote the registered controller" }
        val other = SwitchWriteHub.controller("hub-other", FakeStore(initial = false))
        check(first !== other) { "different keys shared a controller" }
    } finally {
        SwitchWriteHub.clear()
    }
}

private fun hubRefreshAllPullsExternalWrites() {
    SwitchWriteHub.clear()
    try {
        val storeA = FakeStore(initial = false)
        val storeB = FakeStore(initial = false)
        val a = SwitchWriteHub.controller("hub-refresh-a", storeA)
        val b = SwitchWriteHub.controller("hub-refresh-b", storeB)
        val entryA = RecordingEntry()
        val entryB = RecordingEntry()
        a.attach(entryA)
        b.attach(entryB)

        storeA.value = true
        storeB.value = true
        SwitchWriteHub.refreshAll()

        check(entryA.last?.checked == true) { "first hub entry not refreshed" }
        check(entryB.last?.checked == true) { "second hub entry not refreshed" }
        check(storeA.writes == 0 && storeB.writes == 0) { "refreshAll wrote to a store" }
    } finally {
        SwitchWriteHub.clear()
    }
}

private class FakeStore(initial: Boolean) : SwitchStore {
    var value: Boolean = initial
    var writes: Int = 0

    override fun read(): Boolean = value

    override fun write(value: Boolean) {
        this.value = value
        writes++
    }
}

private class RecordingEntry : SwitchEntry {
    val states = mutableListOf<SwitchUiState>()
    val last: SwitchUiState? get() = states.lastOrNull()

    override fun render(state: SwitchUiState) {
        states += state
    }
}
