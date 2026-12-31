// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import androidx.annotation.Keep
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart

/** Inference can approve a source span, but can never contribute text. */
internal object SpeechEditor {
    private val protected = Regex("[“”「」『』\"<>]|原话|原文|逐字|口头禅|语气词|是不是|对不对|不对劲|不对称|不对等|不对付|不对吗|不对吧")
    private val filler = Regex("^(?:嗯|呃+|那个[，, ])[，, ]*(?=我想|我要|我们|我有|请问|麻烦|可以|今天|明天|明早|早上|下午|晚上|刚才|帮我)")
    private val stutter = Regex("^(我|你|他)\\1{1,2}(?=想|需要|明天|今天|打算|准备|已经|刚才)")
    private val action = Regex("(发给|通知|联系|转给|安排给)([\\u3400-\\u9fff]{2,4})[，,。 ]*(?:不对|说错了)[，,。 ]*(?:改成|是)?\\1([\\u3400-\\u9fff]{2,4})")
    private val unsafe = Regex("[没勿别否禁止不无未非]|不要|取消|或者|还是|如果|假如|是否|[?？]")
    private val objectBoundary = Regex("((?:接|等|找|联系|通知|发给)[你她他])(说错了)")
    private fun eligible(text: String) = text.length in 4..512 && !protected.containsMatchIn(text) &&
        !DictationIntent.preserve(text) && !DictationRepair.disallow(text) &&
        SpeechEditGuard.allow(text.replace(objectBoundary, "$1，$2"))

    // Compile the small parser off the UI thread. Never load either recognizer here.
    fun prepare() {
        draft("通知甲经理不对通知乙经理", true)
    }

    private val formatting = Regex("[，。！？；、：,!?;:。\\s]")
    fun needsChoice(original: String, revised: String): Boolean {
        if (original == revised || revised.isBlank() || original.isBlank()) return false
        return original.replace(formatting, "") != revised.replace(formatting, "")
    }

    fun draft(text: String, punctuation: Boolean): String = SpokenChinese.suggest(text, punctuation)

    fun local(text: String, punctuation: Boolean = true): String {
        if (text.length !in 4..512) return text
        if ("我说的是" in text || "留着" in text || "不是" in text || "说反了" in text) {
            DictationRepair.explicitCorrection(text)?.let { return it }
        }
        val changing = "不对" in text || "说错了" in text || "口误" in text || "哦不" in text
        val special = "月份了" in text || "说反了" in text || "又数了一下" in text || ("等等" in text && "还是" in text)
        val list = punctuation && "第一" in text && "第二" in text
        val fillerPresent = '嗯' in text || '呃' in text || "那个" in text
        val duplicate = text[0] == text[1] || '，' in text || ',' in text || ' ' in text
        if (!changing && !special && !list && !fillerPresent && !duplicate) return text
        if (!changing && !special && !list && !fillerPresent && text[0] != text[1] &&
            !DictationRepair.mayRestart(text)) return text
        if (!eligible(text)) return text
        val trimmed = if (fillerPresent) text.replaceFirst(filler, "") else text
        val base = if (trimmed.length > 1 && trimmed[0] == trimmed[1]) trimmed.replaceFirst(stutter, "$1") else trimmed
        val smooth = DictationRepair.smooth(base)
        if (special || (changing && smooth != text)) DictationRepair.explicitCorrection(smooth)?.let { return it }
        val span = if (changing) DictationSpans.correct(smooth) else smooth
        val corrected = if ((changing || special) && span == smooth) DictationRepair.repair(smooth) else span
        return if (list) DictationSpans.layout(corrected) else corrected
    }

    fun proposal(text: String): String? {
        if (!eligible(text) || text.length > 96) return null
        val m = action.find(text) ?: return null
        val (verb, old, new) = m.destructured
        val prefix = text.take(m.range.first)
        val tail = text.drop(m.range.last+1)
        if (tail.isNotBlank() && tail.first() !in "，,。！ ") return null
        if (old.any { it in "和与及或再也" } || new.any { it in "和与及或再也" }) return null
        if (unsafe.containsMatchIn(prefix + old + new + text.drop(m.range.last+1))) return null
        return prefix + verb + new + text.drop(m.range.last+1)
    }

    fun accept(source: String, response: String): String {
        val target = proposal(source) ?: return source
        val punctuation = Regex("[，。！？、,!?\\s]")
        return if (target.replace(punctuation, "") == response.replace(punctuation, "")) target else source
    }

    fun clean(context: Context, raw: String): String {
        val text = local(raw)
        return if (proposal(text) == null) text else accept(text, SpeechEditNative.suggest(context, text))
    }

    // A slow or unavailable model cannot stall the IME or overwrite a later edit.
    fun review(scope: CoroutineScope, context: Context, text: String, done: (String) -> Unit) {
        if (text.length !in 4..96 || !action.containsMatchIn(text) || !eligible(text)) return done(text)
        val fast = local(text, false)
        if (fast != text) return done(fast)
        val proposed = proposal(text) ?: return done(text)
        if (SpeechEditNative.busy() || VoiceMemoryGuard.conserve(VoiceMemoryGuard.headroom(context))) return done(text)
        val ticket = SpeechEditNative.next()
        var delivered = false
        val limit = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                delay(120)
                delivered = true
                done(text)
            } finally {
                // Cancel the native ticket on timeout *and* on editor/window teardown.
                SpeechEditNative.cancel(ticket)
            }
        }
        scope.launch(Dispatchers.Default) {
            val answer = runCatching { SpeechEditNative.run(context, text, ticket) }.getOrDefault("")
            kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                if (!delivered && limit.isActive) {
                    delivered = true
                    limit.cancel()
                    done(if (answer == proposed) proposed else accept(text, answer))
                }
            }
        }
    }
}

@Keep
internal object SpeechEditNative {
    private var instruction: String? = null
    private val serial = AtomicLong()
    @Volatile private var active = -1L
    private external fun infer(prompt: ByteArray, ticket: Long, fd: Int, offset: Long): ByteArray
    private external fun stop(ticket: Long)
    private external fun unload()
    @Suppress("UNUSED_PARAMETER") private fun publish(bytes: ByteArray) = Unit
    fun next() = serial.incrementAndGet()
    fun busy() = active != -1L
    fun cancel(ticket: Long) {
        serial.compareAndSet(ticket, ticket + 1)
        if (active == ticket) runCatching { stop(ticket) }
    }
    fun suggest(context: Context, text: String) = run(context, text, next())
    @Synchronized fun run(context: Context, text: String, ticket: Long): String {
        if (ticket != serial.get()) return ""
        System.loadLibrary("seesea_edit")
        val system = instruction ?: context.assets.open("voice/edit/system.txt").bufferedReader()
            .use { it.readText().trim() }.also { instruction = it }
        val prompt = "<|im_start|>system\n$system<|im_end|>\n<|im_start|>user\n$text<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
        return context.assets.openFd("voice/edit/voice-clean.gguf").use {
            check(it.length == 396704800L)
            active = ticket
            try {
                if (ticket != serial.get()) return ""
                infer(prompt.toByteArray(), ticket, it.parcelFileDescriptor.fd, it.startOffset).decodeToString().trim()
            } finally {
                active = -1L
                unload()
            }
        }
    }
}

