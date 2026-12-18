/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The voice downloads prefer the domestic Hugging Face mirror, then ModelScope where the
 * repository is mirrored, and fall back to the official host. These tests pin the candidate URL
 * order, because a wrong order means "no fallback at all" on devices where the mirror is throttled
 * or temporarily down.
 */
class VoiceModelMirrorsTest {

    @Test
    fun repositoryUrlsPreferTheDomesticMirror() {
        val urls = VoiceModelMirrors.repositoryUrls(
            "csukuangfj/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23",
            "encoder-epoch-99-avg-1.int8.onnx",
        )
        assertEquals(
            listOf(
                "https://hf-mirror.com/csukuangfj/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23/resolve/main/encoder-epoch-99-avg-1.int8.onnx",
                "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23/resolve/main/encoder-epoch-99-avg-1.int8.onnx",
            ),
            urls,
        )
    }

    @Test
    fun voiceRepositoriesWithoutAModelScopeCopyDoNotGetAModelScopeUrl() {
        // The sherpa-onnx repositories are not mirrored on ModelScope; pretending they are would
        // add a guaranteed 404 (and two retries) to every voice-model download.
        val urls = VoiceModelMirrors.repositoryUrls(
            "csukuangfj/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17",
            "encoder-epoch-99-avg-1.int8.onnx",
        )
        assertEquals(2, urls.size)
        assertEquals(false, urls.any { it.contains("modelscope.cn") })
    }

    @Test
    fun modelScopeUrlUsesMasterAndTheModelsPrefix() {
        assertEquals(
            "https://modelscope.cn/models/ranger810/punct-pack/resolve/master/model.int8.onnx",
            VoiceModelMirrors.modelScopeUrl("ranger810/punct-pack", "model.int8.onnx"),
        )
    }

    @Test
    fun mirroredPackIsTriedOnEveryHostInOrder() {
        val repository = "ranger810/sherpa-onnx-punct-ct-transformer-zh-en-vocab272727-2024-04-12-int8"
        val base = "https://hf-mirror.com/$repository/resolve/main/"
        assertEquals(repository, VoiceModelMirrors.huggingFaceRepository(base))
        assertEquals(
            listOf(
                "https://hf-mirror.com/$repository/resolve/main/model.int8.onnx",
                "https://modelscope.cn/models/$repository/resolve/master/model.int8.onnx",
                "https://huggingface.co/$repository/resolve/main/model.int8.onnx",
            ),
            VoiceModelMirrors.packUrls(base, "model.int8.onnx"),
        )
    }

    @Test
    fun packOnAnotherHostKeepsItsSingleUrl() {
        val base =
            "https://github.com/lib123sis-lab/penguin-lexicon-resources/releases/download/handwriting-v1/"
        assertNull(VoiceModelMirrors.huggingFaceRepository(base))
        assertEquals(
            listOf(base + "handwriting-v1.zip"),
            VoiceModelMirrors.packUrls(base, "handwriting-v1.zip"),
        )
    }

    @Test
    fun nonHuggingFaceOrMalformedBasesHaveNoRepository() {
        assertNull(VoiceModelMirrors.huggingFaceRepository("https://example.com/pack/"))
        assertNull(VoiceModelMirrors.huggingFaceRepository("https://hf-mirror.com/org/pack/download/"))
        assertNull(VoiceModelMirrors.huggingFaceRepository("https://hf-mirror.com/resolve/main/"))
    }
}
