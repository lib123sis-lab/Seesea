import java.security.MessageDigest

// SPDX-License-Identifier: LGPL-2.1-or-later
// Keep the pinned source archive in git. Package only its six model files, so the
// native AssetManager path works without an installed copy in files/voice.
val prepareBundledVoice by tasks.registering(Sync::class) {
    val archive = layout.projectDirectory.file("src/main/assets/voice/model-qwen3-asr.zip")
    val expected = mapOf(
        "conv_frontend.onnx" to "d22dc4423e0940e49884e903d2ea2f7e5567c14fc1aed97e4e26d6b8f208ef9e",
        "encoder.int8.onnx" to "60748d3e6744a57c9c91e1b17424a6c2990567e8adceb0783940c03ed98fa9d9",
        "decoder.int8.onnx" to "4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771",
        "tokenizer/merges.txt" to "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5",
        "tokenizer/vocab.json" to "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910",
        "tokenizer/tokenizer_config.json" to "4942d005604266809309cabc9f4e9cb89ce855d59b14681fdc0e1cc62ea26c4c",
    )
    inputs.property("modelChecksums", expected)
    val output = layout.buildDirectory.dir("generated/bundledVoice/assets").get().asFile
    into(output)
    from(zipTree(archive.asFile)) {
        include(expected.keys)
        includeEmptyDirs = false
        into("voice/qwen3-asr")
    }
    duplicatesStrategy = DuplicatesStrategy.FAIL
    doLast {
        val buffer = ByteArray(64 * 1024)
        for ((name, sha) in expected) {
            val digest = MessageDigest.getInstance("SHA-256")
            output.resolve("voice/qwen3-asr/$name").inputStream().use { stream ->
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == sha) {
                "Unexpected bilingual speech asset: $name"
            }
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(prepareBundledVoice) }
