import java.security.MessageDigest

// SPDX-License-Identifier: LGPL-2.1-or-later
// Keep the pinned source archive in git. Package only its four children, so the
// native AssetManager path works without an installed copy in files/voice.
val prepareBundledVoice by tasks.registering(Sync::class) {
    val archive = layout.projectDirectory.file("src/main/assets/voice/model-bilingual.zip")
    val expected = mapOf(
        "encoder.int8.onnx" to "8fa764187a261844f859d7143ebaa563af5d10adfece4c18a8f414c88cba2a9b",
        "decoder.int8.onnx" to "1a70c593d71e53f023f5f55b0b4cfff5055abb786ee3992e5f63dc2e273cc4fa",
        "joiner.int8.onnx" to "1ed689c5ed19dbaa725d9d191bb4822b5f4855a39e1ffd28cbc1f340d25b2ee0",
        "tokens.txt" to "a8e0e4ec53810e433789b54a5c0134a7eaa2ffca595a6334d54c00da858841d3",
    )
    inputs.property("modelChecksums", expected)
    val output = layout.buildDirectory.dir("generated/bundledVoice/assets").get().asFile
    into(output)
    from(zipTree(archive.asFile)) {
        include(expected.keys)
        includeEmptyDirs = false
        into("voice/bilingual")
    }
    duplicatesStrategy = DuplicatesStrategy.FAIL
    doLast {
        val buffer = ByteArray(64 * 1024)
        for ((name, sha) in expected) {
            val digest = MessageDigest.getInstance("SHA-256")
            output.resolve("voice/bilingual/$name").inputStream().use { stream ->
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
