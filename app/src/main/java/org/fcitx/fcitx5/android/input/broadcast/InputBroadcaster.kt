/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.broadcast

import android.view.inputmethod.EditorInfo
import org.fcitx.fcitx5.android.core.Action
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxEvent.CandidateListEvent
import org.fcitx.fcitx5.android.core.FcitxEvent.InputPanelEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.ScopeEvent
import org.mechdancer.dependency.UniqueComponent
import timber.log.Timber
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Fan-out for input-session state.
 *
 * REL-3: every broadcast carries a monotonic [currentSequence]. If a receiver falls behind (its
 * callback threw or it was detached across a sequence range) the broadcaster reports a gap once;
 * the view layer then re-reads the cached panel/candidates instead of waiting for the next engine
 * event. Relay-level delivery is isolated per receiver so one failing component cannot starve the
 * others.
 */
class InputBroadcaster : UniqueComponent<InputBroadcaster>(), Dependent, InputBroadcastReceiver {

    private val receivers = ConcurrentLinkedQueue<InputBroadcastReceiver>()

    /** Last sequence each live receiver accepted; absent means it has not seen an event yet. */
    private class Delivery(var sequence: Long? = null)
    private val lastDelivered = IdentityHashMap<InputBroadcastReceiver, Delivery>()

    private var sequence = 0L

    /** Invoked once per detected gap; expected/actual are the missing boundaries. */
    var onSequenceGap: ((expected: Long, actual: Long) -> Unit)? = null

    val currentSequence: Long get() = sequence

    override fun handle(scopeEvent: ScopeEvent) {
        when (scopeEvent) {
            is ScopeEvent.DependencyArrivedEvent -> {
                if (scopeEvent.dependency is InputBroadcastReceiver && scopeEvent.dependency !is InputBroadcaster) {
                    val receiver = scopeEvent.dependency as InputBroadcastReceiver
                    lastDelivered[receiver] = Delivery()
                    receivers.add(receiver)
                }
            }

            is ScopeEvent.DependencyLeftEvent -> {
                if (scopeEvent.dependency is InputBroadcastReceiver && scopeEvent.dependency !is InputBroadcaster) {
                    val receiver = scopeEvent.dependency as InputBroadcastReceiver
                    receivers.remove(receiver)
                    lastDelivered.remove(receiver)
                }
            }
        }
    }

    private fun dispatch(deliver: (InputBroadcastReceiver) -> Unit) {
        val current = ++sequence
        val iterator = receivers.iterator()
        while (iterator.hasNext()) {
            val receiver = iterator.next()
            // A freshly attached receiver starts at the current boundary instead of being
            // reported as a gap: its own attach callback already rendered the current state.
            // A callback can detach its own window. Never put the removed receiver
            // back in the map after delivery, even if the callback throws.
            val delivery = lastDelivered[receiver] ?: continue
            val previous = delivery.sequence ?: (current - 1)
            if (current != previous + 1) onSequenceGap?.invoke(previous + 1, current)
            try {
                receiver.onEventSequence(current)
                deliver(receiver)
                delivery.sequence = maxOf(delivery.sequence ?: current, current)
            } catch (failure: Throwable) {
                // Keep the old watermark so the next event is seen as a gap and the view layer
                // can resync; other receivers still get this event.
                if (delivery.sequence == null) delivery.sequence = previous
                Timber.w(
                    failure,
                    "Input broadcast receiver %s failed at sequence %d",
                    receiver.javaClass.simpleName,
                    current
                )
            }
        }
    }

    override fun onClientPreeditUpdate(data: FormattedText) = dispatch {
        it.onClientPreeditUpdate(data)
    }

    override fun onInputPanelUpdate(data: InputPanelEvent.Data) = dispatch {
        it.onInputPanelUpdate(data)
    }

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) = dispatch {
        it.onStartInput(info, capFlags)
    }

    override fun onImeUpdate(ime: InputMethodEntry) = dispatch {
        it.onImeUpdate(ime)
    }

    override fun onCandidateUpdate(data: CandidateListEvent.Data) = dispatch {
        it.onCandidateUpdate(data)
    }

    override fun onStatusAreaUpdate(actions: Array<Action>) = dispatch {
        it.onStatusAreaUpdate(actions)
    }

    override fun onSelectionUpdate(start: Int, end: Int) = dispatch {
        it.onSelectionUpdate(start, end)
    }

    override fun onWindowAttached(window: InputWindow) = dispatch {
        it.onWindowAttached(window)
    }

    override fun onWindowDetached(window: InputWindow) = dispatch {
        it.onWindowDetached(window)
    }

    override fun onScopeSetupFinished(scope: DynamicScope) = dispatch {
        it.onScopeSetupFinished(scope)
    }

    override fun onPunctuationUpdate(mapping: Map<String, String>) = dispatch {
        it.onPunctuationUpdate(mapping)
    }

    override fun onPreeditEmptyStateUpdate(empty: Boolean) = dispatch {
        it.onPreeditEmptyStateUpdate(empty)
    }

    override fun onReturnKeyDrawableUpdate(resourceId: Int) = dispatch {
        it.onReturnKeyDrawableUpdate(resourceId)
    }

}
