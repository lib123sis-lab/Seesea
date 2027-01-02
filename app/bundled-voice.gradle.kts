import java.security.MessageDigest

// SPDX-License-Identifier: LGPL-2.1-or-later
// Keep the pinned source archive in git. Package only its two model files, so the
// native AssetManager path works without an installed copy in files/voice.
val prepareBundledVoice by tasks.registering(Sync::class) {
    val archive = layout.projectDirectory.file("src/main/assets/voice/model-sensevoice.zip")
    val expected = mapOf(
        "model.int8.onnx" to "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51",
        "tokens.txt" to "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc",
    )
    inputs.property("modelChecksums", expected)
    val output = layout.buildDirectory.dir("generated/bundledVoice/assets").get().asFile
    into(output)
    from(zipTree(archive.asFile)) {
        include(expected.keys)
        includeEmptyDirs = false
        into("voice/sensevoice")
    }
    duplicatesStrategy = DuplicatesStrategy.FAIL
    doLast {
        val buffer = ByteArray(64 * 1024)
        for ((name, sha) in expected) {
            val digest = MessageDigest.getInstance("SHA-256")
            output.resolve("voice/sensevoice/$name").inputStream().use { stream ->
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
