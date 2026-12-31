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
    private val attempt: DictationAttempt? = null,
    private val done: (String?, Int) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var remote: Messenger? = null
    private var bound = false
    private var generation = 0
    private var pending: Message? = null
    private var job: Job? = null
    // One reply, one client. Free-form model English may look exactly like a phrase,
    // but can carry extra details (e.g. "your passport") that the grammar elides.
    private var phraseEnglish: String? = null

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

    private val cache = attempt?.segments?.checked ?: object : LinkedHashMap<String,String>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,String>?) = size > 64
    }
    private suspend fun infer(prompt: String, partial: ((String) -> Unit)? = null): Reply {
        currentCoroutineContext().ensureActive()
        if (attempt?.mayInfer() == false) return Reply(HyService.ERROR, null)
        currentCoroutineContext().ensureActive()
        ModelResidency.enter(ModelResidency.Kind.TRANSLATION, dropIdle)
        val id = ++generation
        val answer = CompletableDeferred<Reply>()
        reply = answer
        stream = partial
        pending = Message.obtain(null, HyService.RUN, id, if (partial == null) HyService.FINAL_ONLY else 0).apply {
            replyTo = inbox
            data = Bundle().apply { putString(HyService.TEXT, prompt) }
        }
        if (remote != null) sendPending()
        else if (!bound) {
            bound = app.bindService(Intent(app, HyService::class.java), binding, Context.BIND_AUTO_CREATE)
            check(bound)
        }
        return try {
            withTimeout(attempt?.remainingMs() ?: 180_000L) { answer.await() }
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

    private fun reportFailure(code: Int) {
        busy = false
        done(null, when (code) {
            HyService.TOO_LONG -> R.string.hy_too_long
            HyService.STORAGE -> R.string.hy_storage
            else -> R.string.hy_error
        })
    }

    private fun dictationPrompt(from: Int, to: Int, text: String) =
        if (attempt?.preferPlain == true) HyPrompt.build(from, to, text, emptyList(), plain = true)
        else HyPrompt.dictation(from, to, text)

    fun request(from: Int, to: Int, text: String, styleOverride: Int? = null, dictation: Boolean = false) {
        val phraseRoute = dictation && ((from == 0 && to == 1) ||
            (from == 1 && to == 0 && phraseEnglish == text))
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
                // Only translate a complete controlled utterance. Keep personal terms, special
                // spans, other language pairs and the regular translator on the original path.
                if (phraseRoute &&
                    text.length in 4..120 && parts.size == 1 && !parts[0].literal && parts[0].text == text) {
                    val direct = withContext(Dispatchers.IO) {
                        DictationPhrases.translate(text, toEnglish = to == 1)?.takeIf {
                            HyQuality.accept(text, it, tag) && terms(text).isEmpty()
                        }
                    }
                    ensureActive()
                    if (direct != null) {
                        if (to == 1) phraseEnglish = direct
                        busy = false
                        done(direct, 0)
                        return@launch
                    }
                }
                val out = StringBuilder()
                val documentStyle = styleOverride ?: if (text.length > 180) {
                    withContext(Dispatchers.Default) { HyPrompt.inferredStyle(text, rewrite).takeIf { it != 0 } }
                } else null
                // Never merge across a personal term. A failed batch retries the original
                // segments without exposing or caching a potentially incomplete translation.
                val original = attempt?.original.orEmpty()
                val groups = if (dictation && !rewrite && parts.size > 1) withContext(Dispatchers.IO) {
                    DictationBatch.dictation(parts, to == 1, original, text).filterValues { terms(it.text).isEmpty() }
                } else emptyMap()
                var consumed = 0
                var separateNumbers = false
                for ((index, part) in parts.withIndex()) {
                    if (index < consumed) continue
                    ensureActive()
                    if (!rewrite) out.append(HyDocument.separator(parts.getOrNull(index - 1), part, tag, out.lastOrNull()))
                    val group = groups[index]
                    if (group != null) {
                        val prompt = dictationPrompt(from, to, group.text)
                        val batch = cache[prompt] ?: if (attempt?.mayBatch(prompt) == false) null else run {
                            if (out.isNotEmpty() && conserving()) delay(240)
                            val answer = infer(prompt)
                            ensureActive()
                            if (answer.what != HyService.OK && answer.what != HyService.TOO_LONG) {
                                reportFailure(answer.what)
                                return@launch
                            }
                            val checked = answer.text?.takeIf { answer.what == HyService.OK &&
                                HyQuality.accept(group.text, it, tag) &&
                                if (group.wholeUtterance) DictationContext.complete(original, text, it, to == 1)
                                else DictationBatch.complete(group.text, it) }
                            if (checked != null) cache[prompt] = checked else attempt?.rejectBatch(prompt)
                            checked
                        }
                        if (batch != null) {
                            out.append(batch)
                            consumed = group.end
                            if (tag == "zh" && consumed < parts.size) onPartial(out.toString())
                            continue
                        }
                        separateNumbers = group.wholeUtterance && to == 1
                    }
                    if (separateNumbers && DictationContext.needsSpace(out.lastOrNull(), part.text, part.literal)) out.append(' ')
                    if (part.literal || (!rewrite && HyDocument.alreadyTarget(part.text, tag, HyPrompt.languages.getOrNull(from)))) { out.append(part.text); continue }
                    val prompt = withContext(Dispatchers.IO) {
                        val matches = if (rewrite) emptyList() else terms(part.text)
                        if (dictation && matches.isEmpty() && part.text.length <= 160)
                            dictationPrompt(from, to, part.text)
                        else HyPrompt.build(from,to,part.text,matches,documentStyle)
                    }
                    val value = cache[prompt] ?: run {
                        if (out.isNotEmpty() && conserving()) delay(240)
                        // Avoid copying the entire translated document on every decoder token.
                        val completed = out.toString()
                        var nextUpdate = 0L
                        val interval = if (conserving()) 180L else 80L
                        // The comparison panel only shows the Chinese return leg.
                        var msg = if (dictation && tag == "en") infer(prompt) else infer(prompt) { prefix ->
                            val now = SystemClock.uptimeMillis()
                            if (!rewrite && now >= nextUpdate && HyQuality.safePrefix(part.text, prefix, returningVoice = dictation && tag == "zh")) {
                                nextUpdate = now + interval
                                onPartial(completed + part.output(prefix))
                            }
                        }
                        ensureActive()
                        if (!rewrite && msg.what == HyService.OK && !HyQuality.accept(part.text, msg.text, tag)) {
                            val fallback = HyPrompt.build(from, to, part.text, emptyList(), plain = true)
                            if (fallback != prompt && attempt?.retryPlain() != false) msg = infer(fallback)
                            ensureActive()
                        }
                        val value = msg.text
                        if (msg.what != HyService.OK || value.isNullOrBlank() ||
                            (!rewrite && !HyQuality.accept(part.text, value, tag))) {
                            reportFailure(msg.what)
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
                    if (!rewrite && (!dictation || tag == "zh") && index < parts.lastIndex && parts[index + 1].text.contains('\n')) {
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
        phraseEnglish = null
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
        // A retry can use validated segments until the owning panel closes.
        if (attempt == null) cache.clear()
        scope.cancel()
    }
}
