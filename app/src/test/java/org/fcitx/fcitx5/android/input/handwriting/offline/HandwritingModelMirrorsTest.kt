// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The archive download chain: hf-mirror first, ModelScope only for repositories verified there,
 * huggingface.co last, and the catalogue's own (GitHub accelerator) sources afterwards.
 */
class HandwritingModelMirrorsTest {

    private val githubSources = listOf(
        "https://gh-proxy.com/https://github.com/lib123sis-lab/penguin-lexicon-resources/releases/download/handwriting-v1/handwriting-v1.zip",
        "https://github.com/lib123sis-lab/penguin-lexicon-resources/releases/download/handwriting-v1/handwriting-v1.zip",
    )

    @Test
    fun huggingFaceCopyTriesTheDomesticMirrorFirst() {
        val urls = HandwritingModelMirrors.archiveUrls(
            HandwritingModelMirrors.HuggingFace("lib123sis-lab/penguin-lexicon-resources", "handwriting-v1.zip"),
            githubSources,
        )
        assertEquals(4, urls.size)
        assertEquals(
            "https://hf-mirror.com/lib123sis-lab/penguin-lexicon-resources/resolve/main/handwriting-v1.zip",
            urls[0],
        )
        assertEquals(
            "https://huggingface.co/lib123sis-lab/penguin-lexicon-resources/resolve/main/handwriting-v1.zip",
            urls[1],
        )
        assertEquals(githubSources, urls.drop(2))
    }

    @Test
    fun modelScopeIsInsertedOnlyForAVerifiedRepository() {
        val verified = HandwritingModelMirrors.huggingFaceUrls(
            HandwritingModelMirrors.HuggingFace(
                "ranger810/sherpa-onnx-punct-ct-transformer-zh-en-vocab272727-2024-04-12-int8",
                "model.int8.onnx",
            )
        )
        assertEquals(3, verified.size)
        assertTrue(verified[1].startsWith("https://modelscope.cn/models/"))

        val unverified = HandwritingModelMirrors.huggingFaceUrls(
            HandwritingModelMirrors.HuggingFace("lib123sis-lab/penguin-lexicon-resources", "handwriting-v1.zip")
        )
        assertEquals(2, unverified.size)
        assertTrue(unverified.none { it.contains("modelscope") })
    }

    @Test
    fun githubReleaseSourcesAreUsedWhenNoHuggingFaceCopyIsDeclared() {
        assertEquals(githubSources, HandwritingModelMirrors.archiveUrls(null, githubSources))
    }

    @Test
    fun duplicateAndInsecureUrlsAreDroppedWhileOrderIsKept() {
        val urls = HandwritingModelMirrors.archiveUrls(
            null,
            githubSources + githubSources.first() + listOf("http://insecure.example/archive.zip", " "),
        )
        assertEquals(githubSources, urls)
    }
}
