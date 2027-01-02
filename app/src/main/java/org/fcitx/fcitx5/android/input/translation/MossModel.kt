// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.translation

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.security.MessageDigest
import java.util.Random
import java.util.concurrent.CancellationException
import java.util.concurrent.FutureTask

internal object MossLanguages {
    val supported = setOf("zh","en","de","es","fr","ja","it","he","ko","ru",
        "fa","ar","pl","pt","cs","da","sv","hu","el","tr")

    fun language(tag: String) = when (val code = tag.substringBefore('-').lowercase()) {
        "iw" -> "he"
        else -> code.takeIf(supported::contains)
    }

    fun voice(code: String) = when (code) {
        "zh" -> "Lingyu"
        "ja" -> "Saki"
        "de" -> "Ava"
        else -> "Bella"
    }

    // The codec emits 12.5 frames/s. A very short prompt can occasionally loop
    // for many seconds. Allow slow speech and expanded readings of numerals.
    fun frameLimit(text: String): Int {
        var budget = 14
        var pos = 0
        while (pos < text.length) {
            val cp = text.codePointAt(pos)
            budget += when {
                Character.isDigit(cp) -> 18
                Character.isLetter(cp) -> if (cp in 0x3040..0xD7AF || cp >= 0x20000) 8 else 4
                Character.isWhitespace(cp) -> 0
                else -> 2
            }
            if (budget >= 180) return 180
            pos += Character.charCount(cp)
        }
        return budget
    }

    fun end(text: String, start: Int, language: String): Int {
        val limit = if (language in listOf("zh", "ja", "ko")) 32 else 98
        return SpeechBoundary.end(text, start, limit)
    }
}

/** ONNX resolves external weights next to the graph, so materialize only on first use.
 * Called only from the serial speech worker. No model files enter user backups. */
internal object MossFiles {
    private const val path = "tts/moss"
    fun prepare(context: Context): File {
        val files = context.assets.open("$path/sha256.txt").bufferedReader().use { it.readLines() }
        val dir = File(context.noBackupFilesDir, "moss-tts")
        check(dir.isDirectory || dir.mkdirs())
        val marker = File(dir, "ready")
        fun snapshot() = files.joinToString("\n") { row ->
            val file = File(dir, row.substringAfter("  "))
            "$row  " + file.length()
        }
        if (marker.isFile && marker.readText() == snapshot()) return dir
        marker.delete()
        for (line in files) {
            val name = line.substringAfter("  ")
            val target = File(dir, name)
            val part = File(dir, "$name.tmp")
            try {
                val hash = MessageDigest.getInstance("SHA-256")
                context.assets.open("$path/$name").use { source ->
                    part.outputStream().use { stream ->
                        val bytes = ByteArray(128 * 1024)
                        while (true) {
                            val n = source.read(bytes)
                            if (n < 0) break
                            hash.update(bytes, 0, n)
                            stream.write(bytes, 0, n)
                        }
                    }
                }
                check(hash.digest().joinToString("") { "%02x".format(it) } == line.take(64))
                check(part.renameTo(target))
            } finally { part.delete() }
        }
        marker.writeText(snapshot())
        return dir
    }
}

/** Single-owner autoregressive inference. Keep KV tensors native between steps. */
internal class MossModel(private val dir: File) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val tokenizer = MossTokenizer(File(dir, "tokenizer.model"))
    private val prompts = JSONObject(File(dir, "prompts.json").readText())
    private val graphs = mutableListOf<OrtSession>()

    private fun graph(name: String) = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(2)
        options.setInterOpNumThreads(1)
        options.setMemoryPatternOptimization(false)
        options.setCPUArenaAllocator(false)
        options.addConfigEntry("session.intra_op.allow_spinning", "0")
        env.createSession(File(dir, "$name.onnx").absolutePath, options).also { synchronized(graphs) { graphs.add(it) } }
    }
    private val prefill by lazy { graph("moss_tts_prefill") }
    private val sample by lazy { graph("moss_tts_local_fixed_sampled_frame") }
    private val step by lazy { graph("moss_tts_decode_step") }
    private val decode by lazy { graph("moss_audio_tokenizer_decode_full") }

    // Only initialization is parallel. All synthesis, cache access and closing
    // stay on the playback worker. Join before release even on a failed load.
    private var ready = false
    fun prepareGraphs(active: () -> Boolean) {
        if (ready || !active()) return
        val companion = FutureTask<Unit> {
            if (active()) sample
            if (active()) decode
            Unit
        }
        Thread(companion, "Seesea-TTS-load").start()
        try {
            if (active()) prefill
            if (active()) step
        } finally {
            companion.get()
        }
        ready = graphs.size == 4
    }

    override fun close() {
        graphs.forEach { runCatching { it.close() } }
        graphs.clear()
    }

    private fun prompt(text: String, language: String): IntArray {
        val ids = tokenizer.encode(text)
        require(ids.isNotEmpty() && ids.size <= 512 && 0 !in ids)
        val data = ArrayList<Int>()
        fun token(id: Int) {
            data.add(id)
            repeat(16) { data.add(1024) }
        }
        fun tokens(key: String) {
            val list = prompts.getJSONArray(key)
            repeat(list.length()) { token(list.getInt(it)) }
        }
        token(4)
        tokens("user_prompt_prefix_token_ids")
        token(6)
        val voice = prompts.getJSONArray(MossLanguages.voice(language))
        repeat(voice.length()) { i ->
            data.add(8)
            val row = voice.getJSONArray(i)
            repeat(16) { data.add(row.getInt(it)) }
        }
        token(7)
        tokens("user_prompt_after_reference_token_ids")
        ids.forEach(::token)
        tokens("assistant_prompt_prefix_token_ids")
        token(6)
        return data.toIntArray()
    }

    private fun ints(values: IntArray, vararg dims: Long) =
        OnnxTensor.createTensor(env, IntBuffer.wrap(values), dims)

    private fun floats(values: FloatArray, vararg dims: Long) =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(values), dims)

    private fun advance(row: IntArray, n: Int, state: OrtSession.Result): OrtSession.Result {
        return ints(row, 1, 1, 17).use { input ->
            ints(intArrayOf(n), 1).use { length ->
                val args = linkedMapOf("input_ids" to input, "past_valid_lengths" to length)
                repeat(12) { layer ->
                    args["past_key_$layer"] = state[1 + layer*2] as OnnxTensor
                    args["past_value_$layer"] = state[2 + layer*2] as OnnxTensor
                }
                step.run(args)
            }
        }
    }

    private fun next(hidden: OnnxTensor, seen: IntArray, rng: Random): IntArray? {
        val src = hidden.floatBuffer
        val last = FloatArray(768)
        src.position(src.limit() - last.size)
        src.get(last)
        floats(last, 1, 768).use { h ->
            ints(seen, 1, 16, 1024).use { mask ->
                floats(floatArrayOf(rng.nextFloat()), 1).use { a ->
                    floats(FloatArray(16) { rng.nextFloat() }, 1, 16).use { u ->
                        sample.run(mapOf("global_hidden" to h, "repetition_seen_mask" to mask,
                            "assistant_random_u" to a, "audio_random_u" to u)).use { out ->
                            if ((out[0] as OnnxTensor).intBuffer.get(0) == 0) return null
                            return IntArray(16).also { (out[1] as OnnxTensor).intBuffer.get(it) }
                        }
                    }
                }
            }
        }
    }

    fun synthesize(text: String, language: String, active: () -> Boolean): ShortArray {
        val input = prompt(text, language)
        val limit = MossLanguages.frameLimit(text)
        val seed = MossProsody.firstSeed(language, limit)
        fun take(v: Long) = generate(text, input, limit, v, active)
        val first = take(seed)
        // A large gap in an isolated short word can precede a hallucinated
        // repetition. Retry at most once. Never discard a clause or trim words.
        if (first != null && (first.longestGap < 65 || text.length > 12 ||
            text.any(Char::isWhitespace) || text.any(Char::isDigit))) return first.pcm
        val other = take(MossProsody.retrySeed(language, seed))
        if (first == null) return other?.pcm ?: error("Speech exceeded the utterance budget")
        return if (other != null && other.longestGap < first.longestGap) other.pcm else first.pcm
    }

    private fun generate(text: String, input: IntArray, limit: Int, seed: Long, active: () -> Boolean): MossProsody.Take? {
        fun guard() { if (!active()) throw CancellationException() }
        val count = input.size / 17
        val seen = IntArray(16 * 1024)
        val codes = IntArray(limit * 16)
        val row = IntArray(17)
        row[0] = 9
        val rng = Random(seed)
        guard()
        var state = ints(input, 1, count.toLong(), 17).use { ids ->
            ints(IntArray(count){ 1 }, 1, count.toLong()).use { mask ->
                prefill.run(mapOf("input_ids" to ids, "attention_mask" to mask))
            }
        }
        var frames = 0
        try {
            while (true) {
                guard()
                val frame = next(state[0] as OnnxTensor, seen, rng) ?: break
                if (frames >= limit) return null
                frame.forEachIndexed { i, id ->
                    check(id in 0..1023)
                    seen[1024 * i + id] = 1
                    row[1 + i] = id
                    codes[frames * 16 + i] = id
                }
                guard()
                val previous = state
                state = advance(row, count + frames, previous)
                previous.close()
                frames++
            }
        } finally { state.close() }
        guard()
        if (frames == 0) return null
        ints(codes.copyOf(frames*16), 1, frames.toLong(), 16).use { audio ->
            ints(intArrayOf(frames), 1).use { lengths ->
                decode.run(mapOf("audio_codes" to audio, "audio_code_lengths" to lengths)).use { output ->
                    val samples = (output[0] as OnnxTensor).floatBuffer
                    val n = samples.remaining() / 2
                    check(n > 0)
                    var peak = 0
                    val pcm = ShortArray(n) { index ->
                        val y = (samples.get(index) + samples.get(index + n)) * 0.5f
                        check(y.isFinite())
                        val value = (y.coerceIn(-1f, 1f) * 31500).toInt()
                        peak = maxOf(peak, kotlin.math.abs(value))
                        value.toShort()
                    }
                    check(peak > 64)
                    return MossProsody.smooth(text, pcm, peak)
                }
            }
        }
    }
}
