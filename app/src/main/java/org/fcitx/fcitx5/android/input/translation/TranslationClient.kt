// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import android.content.*
import org.fcitx.fcitx5.android.data.translation.HyDocument
import org.fcitx.fcitx5.android.data.translation.HyQuality
import org.fcitx.fcitx5.android.data.translation.HyRewrite
import android.os.*
import kotlinx.coroutines.*
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.dict.TranslationTerms
import org.fcitx.fcitx5.android.data.translation.HyPrompt
import org.fcitx.fcitx5.android.data.translation.HyService
import org.fcitx.fcitx5.android.core.runtime.ModelResidency

/** One outstanding request per visible panel. Source and language changes invalidate the reply. */
internal class TranslationClient(
    private val app: Context,
    private val onPartial: (String) -> Unit = {},
    private val done: (String?, Int) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var remote: Messenger? = null
    private var bound = false
    private var generation = 0
    private var pending: Message? = null
    private var job: Job? = null

    var busy = false
        private set

    // Handler recycles the incoming Message as soon as this callback returns.
    private data class Reply(val what: Int, val text: String?)
    private var reply: CompletableDeferred<Reply>? = null
    private var stream: ((String) -> Unit)? = null
    private val inbox = Messenger(Handler(Looper.getMainLooper()) { msg ->
        if (busy && msg.arg1 == generation) {
            if (msg.what == HyService.PARTIAL) {
                msg.data.getString(HyService.TEXT)?.let { stream?.invoke(it) }
            } else reply?.complete(Reply(msg.what, msg.data.getString(HyService.TEXT)))
        }
        true
    })
    private var preparation: ModelResidency.Lease? = null
    private val binding = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (!bound) return
            remote = Messenger(binder)
            if (pending != null) sendPending()
            else if (ModelResidency.allows(preparation) && !conserving()) runCatching {
                remote?.send(Message.obtain(null, HyService.PREPARE))
            }
        }
        override fun onServiceDisconnected(name: ComponentName) = fail()
        override fun onBindingDied(name: ComponentName) = fail()
        override fun onNullBinding(name: ComponentName) = fail()
    }

    private val dropIdle: () -> Unit = {
        cache.clear()
        runCatching { remote?.send(Message.obtain(null, HyService.EVICT_IDLE)) }
        Unit
    }

    private fun unbind() {
        preparation = null
        ModelResidency.forget(dropIdle)
        if (bound) app.unbindService(binding)
        bound = false
        remote = null
    }

    private fun fail() {
        val notify = busy
        cancel()
        unbind()
        if (notify) done(null, R.string.hy_error)
    }

    /** Overlap service startup and integrity verification with the existing edit debounce. */
    fun prepare() {
        if (bound || busy || conserving()) return
        preparation = ModelResidency.reservePrewarm(
            ModelResidency.Kind.TRANSLATION, SystemClock.elapsedRealtime(), dropIdle
        ) ?: return
        bound = runCatching {
            app.bindService(Intent(app, HyService::class.java), binding, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!bound) unbind()
    }

    private fun sendPending() {
        val msg = pending ?: return
        pending = null
        try {
            remote!!.send(msg)
        } catch (_: RemoteException) { fail() }
    }

    private val cache = object : LinkedHashMap<String,String>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,String>?) = size > 64
    }
    private suspend fun infer(prompt: String, partial: (String) -> Unit): Reply {
        ModelResidency.enter(ModelResidency.Kind.TRANSLATION, dropIdle)
        val id = ++generation
        val answer = CompletableDeferred<Reply>()
        reply = answer
        stream = partial
        pending = Message.obtain(null, HyService.RUN, id, 0).apply {
            replyTo = inbox
            data = Bundle().apply { putString(HyService.TEXT, prompt) }
        }
        if (remote != null) sendPending()
        else if (!bound) {
            bound = app.bindService(Intent(app, HyService::class.java), binding, Context.BIND_AUTO_CREATE)
            check(bound)
        }
        return try {
            withTimeout(180_000L) { answer.await() }
        } catch (timeout: TimeoutCancellationException) {
            if (generation == id && pending == null) cancelRemote(id)
            throw timeout
        } finally {
            if (reply === answer) {
                reply = null
                stream = null
            }
        }
    }

    fun conserving(): Boolean {
        val power = app.getSystemService(android.os.PowerManager::class.java) ?: return false
        return power.isPowerSaveMode || (Build.VERSION.SDK_INT >= 29 &&
            power.currentThermalStatus >= android.os.PowerManager.THERMAL_STATUS_MODERATE)
    }

    fun request(from: Int, to: Int, text: String, styleOverride: Int? = null, dictation: Boolean = false) {
        cancel()
        if (text.length > HyPrompt.DOCUMENT_LIMIT) return done(null,R.string.hy_too_long)
        busy = true
        // Store ownership before starting. Immediate bind/send failures may invoke
        // done() synchronously, and that callback may already have started a new job.
        val requestJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val rewrite = from == to
                val tag = HyPrompt.languages[to]
                val parts = withContext(Dispatchers.Default) { HyDocument.parts(text, 0) }
                // Initialize on the first translated segment, inside the IO block below.
                // Literal-only documents need neither dictionary parsing nor a model.
                val terms by lazy { TranslationTerms.forDocument(app, text) }
                val out = StringBuilder()
                val documentStyle = styleOverride ?: if (text.length > 180) {
                    withContext(Dispatchers.Default) { HyPrompt.inferredStyle(text, rewrite).takeIf { it != 0 } }
                } else null
                for ((index, part) in parts.withIndex()) {
                    ensureActive()
                    if (!rewrite) out.append(HyDocument.separator(parts.getOrNull(index - 1), part, tag, out.lastOrNull()))
                    if (part.literal || (!rewrite && HyDocument.alreadyTarget(part.text, tag, HyPrompt.languages.getOrNull(from)))) { out.append(part.text); continue }
                    val prompt = withContext(Dispatchers.IO) {
                        val matches = if (rewrite) emptyList() else terms(part.text)
                        if (dictation && matches.isEmpty() && part.text.length <= 160)
                            HyPrompt.dictation(from, to, part.text)
                        else HyPrompt.build(from,to,part.text,matches,documentStyle)
                    }
                    val value = cache[prompt] ?: run {
                        if (out.isNotEmpty() && conserving()) delay(240)
                        // Avoid copying the entire translated document on every decoder token.
                        val completed = out.toString()
                        var nextUpdate = 0L
                        val interval = if (conserving()) 180L else 80L
                        var msg = infer(prompt) { prefix ->
                            val now = SystemClock.uptimeMillis()
                            if (!rewrite && now >= nextUpdate && HyQuality.safePrefix(part.text, prefix)) {
                                nextUpdate = now + interval
                                onPartial(completed + part.output(prefix))
                            }
                        }
                        ensureActive()
                        if (!rewrite && msg.what == HyService.OK && !HyQuality.accept(part.text, msg.text, tag)) {
                            val fallback = HyPrompt.build(from, to, part.text, emptyList(), plain = true)
                            if (fallback != prompt) msg = infer(fallback) {}
                            ensureActive()
                        }
                        val value = msg.text
                        if (msg.what != HyService.OK || value.isNullOrBlank() ||
                            (!rewrite && !HyQuality.accept(part.text, value, tag))) {
                            busy = false
                            done(null,when(msg.what) {
                                HyService.TOO_LONG -> R.string.hy_too_long
                                HyService.STORAGE -> R.string.hy_storage
                                else -> R.string.hy_error
                            })
                            return@launch
                        }
                        val checked = if (rewrite) HyRewrite.checked(part.text, value) else value
                        if (checked.length <= HyPrompt.LIMIT) cache[prompt] = checked
                        checked
                    }
                    val output = if (rewrite && value != part.text) withContext(Dispatchers.IO) {
                        if (HyRewrite.preservesTerms(part.text, value, terms(part.text))) value else part.text
                    } else value
                    out.append(part.output(output))
                    if (!rewrite && index < parts.lastIndex && parts[index + 1].text.contains('\n')) {
                        // Publish the validated paragraph before waiting on the next one.
                        ensureActive()
                        onPartial(out.toString())
                    }
                }
                busy = false
                stream = null
                reply = null
                done(out.toString(),0)
            } catch (_: TimeoutCancellationException) {
                if (job === coroutineContext[Job]) fail()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (job === coroutineContext[Job]) fail()
            } catch (_: LinkageError) {
                if (job === coroutineContext[Job]) fail()
            }
        }
        job = requestJob
        requestJob.start()
    }

    private fun cancelRemote(id: Int) {
        runCatching {
            remote?.send(Message.obtain(null, HyService.CANCEL, id, 0).apply { replyTo = inbox })
        }
    }

    fun cancel() {
        val sent = busy && reply != null && pending == null
        generation++
        job?.cancel()
        reply?.cancel()
        reply = null
        stream = null
        pending = null
        if (sent) cancelRemote(generation - 1)
        busy = false
    }

    fun close() {
        cancel()
        unbind()
        cache.clear()
        scope.cancel()
    }
}
