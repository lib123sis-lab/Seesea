import java.io.File
import java.security.MessageDigest
import groovy.json.JsonSlurper
import java.util.zip.ZipFile

plugins {
    id("org.fcitx.fcitx5.android.app-convention")
    id("org.fcitx.fcitx5.android.build-metadata")
    id("org.fcitx.fcitx5.android.data-descriptor")
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

apply(from = "bundled-voice.gradle.kts")

val verifyReleaseNotes by tasks.registering {
    val notes = layout.projectDirectory.file("src/main/assets/release-notes.txt")
    val version = android.defaultConfig.versionName
    val code = android.defaultConfig.versionCode
    inputs.file(notes)
    doLast {
        val lines = notes.asFile.readLines()
        check(lines.firstOrNull() == "### $version 更新（$code）" &&
            lines.drop(1).joinToString("\n").trim().length in 8..600) {
            "Write the update summary for $version ($code) in app/src/main/assets/release-notes.txt"
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(verifyReleaseNotes) }

// A public preview is the release binary. Its channel is GitHub metadata only.
tasks.register("assembleSeeseaPreview") {
    group = "build"
    dependsOn("assembleRelease")
}

// Source tables stay in the checkout. Never silently ship a stale compiled projection.
val lexiconAssets = layout.projectDirectory.dir("src/main/assets")
val lexiconTestInputs = files(lexiconAssets.file("lexicon/manifest.json"), lexiconAssets.file("lexicon/full.slx"),
    lexiconAssets.file("lexicon/readings.tsv"), lexiconAssets.file("usr/share/fcitx5/pinyin/t9-full.txt"),
    lexiconAssets.file("ranking/jieba-pos.tsv"), lexiconAssets.dir("dictionaries").asFileTree.matching { include("*.tsv") })
// The JVM replay tests read the checked-in tables directly, outside the classpath.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    inputs.files(lexiconTestInputs).withPropertyName("seeseaLexicon").withPathSensitivity(PathSensitivity.RELATIVE)
}
val verifySeeseaLexicon by tasks.registering {
    val assets = lexiconAssets
    inputs.files(lexiconTestInputs)
    doLast {
        val manifest = JsonSlurper().parse(assets.file("lexicon/manifest.json").asFile) as Map<*, *>
        check(manifest["format"] == "SLX1")
        for (section in listOf("inputs", "outputs")) {
            val entries = manifest[section] as Map<*, *>
            check(entries.isNotEmpty())
            for ((relative, expected) in entries) {
                val file = assets.file((if (section == "outputs") "lexicon/" else "") + relative).asFile
                val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                    .joinToString("") { "%02x".format(it) }
                check(hash == expected) { "Stale lexicon: $relative. Run python tools/lexicon/seesea_lexicon.py" }
            }
        }
    }
}
val verifyBackupCoverage by tasks.registering(Exec::class) {
    group = "verification"
    description = "Reject unreviewed preference keys or stores before packaging"
    val python = providers.environmentVariable("SEESEA_PYTHON").orElse(
        if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3"
    )
    workingDir(rootDir)
    inputs.files(fileTree("src/main/java") { include("**/*.kt", "**/*.java") })
    inputs.files(rootProject.files("tools/ci/check_backup_preferences.py", "tools/ci/backup-preferences.json"))
    commandLine(python.get(), "-B", "tools/ci/check_backup_preferences.py")
}

tasks.named("preBuild") { dependsOn(verifySeeseaLexicon, verifyBackupCoverage) }

// Native data is synchronized through a generated descriptor. Recognition
// models and decorative assets are read directly from APK assets on demand.
configure<DataDescriptorPluginExtension> {
    excludes.set(listOf("lexicon/full.slx", "lexicon/readings.tsv", "lexicon/manifest.json",
        "usr/share/fcitx5/pinyin/t9-full.txt", "handwriting", "keyboards", "voice", "theme", "translation", "ranking", "fonts",
        "usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict",
        "usr/share/fcitx5/pinyin/dictionaries/daily-cn.dict",
        "usr/share/fcitx5/pinyin/dictionaries/personal-cn.dict",
        "dictionaries/common-readings.tsv", "dictionaries/verified-vocabulary.tsv",
        "dictionaries/daily-vocabulary.tsv", "dictionaries/personal-vocabulary.tsv",
        "dictionaries/music-vocabulary.tsv", "dictionaries/hotwords.tsv",
        "dictionaries/v056-daily-source.txt", "dictionaries/v056-additions-source.txt",
        "dictionaries/daily-customphrase"))
}


android {
    namespace = "org.fcitx.fcitx5.android"

    sourceSets.getByName("main") {
        assets.srcDir(layout.buildDirectory.dir("generated/bundledVoice/assets"))
        assets.srcDir("local-support/assets")
        // The Qwen3-ASR JNI library already includes its voice runtime.
        jniLibs.srcDirs("../tools/full-voice/jniLibs")
    }

    defaultConfig {
        applicationId = "seesea.ime"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        release {
            // E2: R8 is opt-in so the default release build keeps matching previous behavior
            // until a device can validate the shrunk build. `-PenableR8=true` turns on
            // minification + resource shrinking; see docs/.../PERF_BASELINE.md.
            if (providers.gradleProperty("enableR8").map(String::toBoolean).getOrElse(false)) {
                isMinifyEnabled = true
                isShrinkResources = true
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

            resValue("mipmap", "app_icon", "@drawable/app_icon_full")
            resValue("mipmap", "app_icon_round", "@drawable/app_icon_full")
            resValue("string", "app_name", "@string/app_name_release")
        }
        debug {
            resValue("mipmap", "app_icon", "@drawable/app_icon_full")
            resValue("mipmap", "app_icon_round", "@drawable/app_icon_full")
            resValue("string", "app_name", "@string/app_name_debug")
        }
    }

    // Use a separate app/data directory for both collection and measurement.
    for (type in listOf("nonMinifiedRelease", "benchmarkRelease")) {
        buildTypes.create(type) {
            initWith(buildTypes.getByName("release"))
            matchingFallbacks += "release"
            applicationIdSuffix = ".benchmark"
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
        }
        sourceSets.getByName(type) {
            java.srcDir("src/performance/java")
            java.srcDir("src/release/java")
        }
    }

    packaging.jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols += "**/*.so"
        pickFirsts += "**/*.so"
    }

    buildFeatures {
        viewBinding = true
    }

    androidResources {
        // Theme artwork: 原 PNG 留在仓库（许可/来源说明见 RESOURCE_LICENSES.md），运行时读取
        // tools/optimize-theme-assets.mjs 生成的同名 .webp，因此这里按 basename 把旧 PNG 剥离出包。
        // 未转换的少量 PNG（sway/portrait/settings-penguin/mascots/nan-kanhai-mature）仍随包，
        // 供 instrumented test 与 CI 资源审计使用。
        // Keep these reproducible dictionary inputs in source, outside the APK.
        // 许可文本必须随包：assets/descriptor.json 会列出 licenses/ 下的每个文件，
        // DataManager.sync() 逐条复制；一旦文件被剥离而描述符仍在，启动即抛 FileNotFoundException
        // （fcitx-main 线程崩溃、输入法弹不出来）。而且 libonnxruntime*.so 始终随包，其许可本就应分发。
        ignoreAssetsPattern = "verified-vocabulary.tsv:common-readings.tsv:daily-vocabulary.tsv:personal-vocabulary.tsv:music-vocabulary.tsv:hotwords.tsv:t9-full.txt:!.svn:!.git:!.ds_store:!*.scc:.*:CVS:thumbs.db:picasa.ini:*~:modern-cn.dict:daily-cn.dict:personal-cn.dict:v056-daily-source.txt:v056-additions-source.txt:daily-customphrase:vocabulary-v054.json:model-en.zip:model-cn.zip:model-qwen3-asr.zip:word-trigram.bin:word-trigram.meta.json:word-bigram.meta.json:angry.png:battlecat.png:calculator_8f.png:celebration.png:celebration_8f.png:confused.png:focused.png:fox.png:goodbye.png:handwriting_8f.png:idle_8f.png:penguin.png:proud.png:puzzled.png:reading_8f.png:resting.png:shy.png:smile.png:stretch.png:success.png:success_8f.png:surprised.png:thinking.png:thinking_8f.png:translation_8f.png:typing_8f.png:warning.png:welcome.png:welcome_8f.png"
        // The bigram model is mmapped straight from the APK (AssetFileDescriptor), so it must be
        // stored instead of deflated.
        // CodeTable reads keyboards/*.bin sequentially on a background
        // thread. Let AAPT compress those six tables, keeping mapped files
        // and handwriting model access unchanged.
        noCompress += listOf(
            "vocab.bin", "zh-bigram.bin", "word-bigram.bin", "word-trigram.bin",
            "directional.bin", "ink-centroids.bin", "ink-pairs.bin", "ink-raster.bin", "model.ncnn.bin"
        )
        noCompress += "gguf"
        // Mapped directly from the APK. Avoid a 16–28 MB Java array per session.
        noCompress += listOf("rec.onnx", "pp-ocrv5-det.onnx", "char_path.ort", "char_image.ort")
        noCompress += listOf("conv_frontend.onnx", "encoder.int8.onnx", "decoder.int8.onnx")
        // Only the ranking ONNX needs openFd. Sherpa streams deflated assets.
        noCompress += "word-lm-all-int8.onnx"
        @Suppress("UnstableApiUsage")
        generateLocaleConfig = true
    }
}

androidComponents {
    for (type in listOf("nonMinifiedRelease", "benchmarkRelease")) {
        onVariants(selector().withBuildType(type)) { variant ->
            variant.sources.manifests.addStaticManifestFile("src/performance/AndroidManifest.xml")
        }
    }
}

kotlin {
    sourceSets.configureEach {
        kotlin.srcDir(layout.buildDirectory.dir("generated/ksp/$name/kotlin"))
    }
}


// The Baseline Profile plugin's cloned source sets contain a provider display name
// as a directory. KSP 2 attempts to parse it as a Windows path before compilation.
gradle.projectsEvaluated {
    for (name in listOf("nonMinifiedRelease", "benchmarkRelease")) {
        val sources = kotlin.sourceSets.getByName(name).kotlin
        val dirs = sources.srcDirs
        if (dirs.any { it.name == "provider(?)" }) {
            sources.setSrcDirs(dirs.filterNot { it.name == "provider(?)" })
            // The concrete directories no longer carry KSP's task dependency.
            val variant = name.replaceFirstChar(Char::uppercaseChar)
            tasks.named("compile${variant}Kotlin") {
                dependsOn("ksp${variant}Kotlin")
            }
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}


baselineProfile {
    mergeIntoMain = true
    automaticGenerationDuringBuild = false
}

// Normal debug builds retain their existing profile behavior.
tasks.matching {
    val profileTask = it.name.contains("ReleaseArtProfile") || it.name.contains("ReleaseL8ArtProfile")
    profileTask && !it.name.contains("NonMinifiedRelease")
}.configureEach {
    enabled = true
}

dependencies {
    baselineProfile(project(":baselineprofile"))
    add("releaseImplementation", libs.androidx.profileinstaller)
    add("nonMinifiedReleaseImplementation", libs.androidx.profileinstaller)
    add("benchmarkReleaseImplementation", libs.androidx.profileinstaller)
    implementation("com.github.Dimezis:BlurView:version-4.0.0")
    implementation(files("libs/onnxruntime-android-classes.jar"))
    implementation(files("libs/bcprov-jdk18on-1.83.jar"))
    implementation(files("libs/sherpa-onnx-classes-2.0.4.jar"))
    ksp(project(":codegen"))
    implementation(project(":lib:common"))
    implementation(project(":lib:lexicon"))
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.autofill)
    implementation(libs.androidx.constraintlayout)
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation(libs.androidx.coordinatorlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.lifecycle.livedata)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.common)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.navigation.fragment)
    implementation(libs.androidx.navigation.ui)
    implementation(libs.androidx.paging)
    implementation(libs.androidx.preference)
    implementation(libs.androidx.recyclerview)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.paging)
    implementation(libs.androidx.startup)
    implementation(libs.androidx.viewpager2)
    implementation(libs.material)
    implementation(libs.dynamicAnimation)
    implementation(libs.arrow.core)
    implementation(libs.arrow.functions)
    implementation(libs.imagecropper)
    implementation(libs.exifinterface)
    implementation(libs.flexbox)
    implementation(libs.dependency)
    implementation(libs.timber)
    implementation(libs.splitties.bitflags)
    implementation(libs.splitties.dimensions)
    implementation(libs.splitties.resources)
    implementation(libs.splitties.views.dsl)
    implementation(libs.splitties.views.dsl.appcompat)
    implementation(libs.splitties.views.dsl.constraintlayout)
    implementation(libs.splitties.views.dsl.coordinatorlayout)
    implementation(libs.splitties.views.dsl.recyclerview)
    implementation(libs.splitties.views.recyclerview)
    implementation(libs.aboutlibraries.core)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.lifecycle.testing)
    androidTestImplementation(libs.junit)
}

configurations {
    configureEach {
        if (name.contains("debug", ignoreCase = true)) {
            exclude(group = "androidx.profileinstaller", module = "profileinstaller")
        }
    }
    all {
        // remove unwanted splitties libraries...
        exclude(group = "com.louiscad.splitties", module = "splitties-appctx")
        exclude(group = "com.louiscad.splitties", module = "splitties-systemservices")
    }
}

// Nine-key asset gate (plan K.301/K.302). Deliberately NOT wired into `check`:
// local builds, because asset regeneration can transiently change descriptor hashes.
// CI runs it directly; release gating additionally uses `--strict`.
tasks.register<Exec>("checkNineKeyAssets") {
    group = "verification"
    description = "Verify t9 descriptor hashes, table shape and curated coverage."
    workingDir = rootProject.projectDir
    commandLine("node", "tools/check-ninekey-assets.mjs", "--check")
}

// I2: APK size report (Tier-1 slimming, 2026-11-24). Standalone like checkNineKeyAssets so local
// builds stay fast; CI or a release run calls it after assemble. Prints the res/assets/lib/dex
// breakdown plus the ten largest entries. Since 2026-11-25 21:37 it only reports: size and asset
// growth never fail the build (experience-first decision).
tasks.register("checkApkBudget") {
    group = "verification"
    description = "Report APK size and asset growth (reference sizes: release 125 MiB / debug 140 MiB). Never fails the build."
    val apkRoot = layout.buildDirectory.dir("outputs/apk")
    doLast {
        val root = apkRoot.get().asFile
        val candidates = root.walkTopDown()
            .filter { it.isFile && it.extension == "apk" }
            .filterNot { it.name.contains("androidTest") }
            .toList()
        if (candidates.isEmpty()) {
            logger.lifecycle(
                "checkApkBudget: no APK under $root — run :app:assembleRelease " +
                    "(or assembleDebug) first; skipped"
            )
            return@doLast
        }
        // Release wins when both variants are present. An unsigned release is fine here: this gate
        // measures package size, not installability.
        val apk = candidates.sortedWith(
            compareByDescending<File> { it.path.contains("release") }
                .thenByDescending { it.lastModified() }
        ).first()
        val isRelease = apk.path.contains("release")
        val variant = if (isRelease) "release" else "debug"
        val budgetMiB = if (isRelease) 125L else 140L
        val limitBytes = budgetMiB * 1024L * 1024L

        val buckets = sortedMapOf<String, Long>()
        val entries = ArrayList<Pair<String, Long>>()
        ZipFile(apk).use { zip ->
            for (entry in zip.entries()) {
                if (entry.isDirectory) continue
                val name = entry.name
                val bucket = when {
                    name.startsWith("res/") -> "res/"
                    name.startsWith("assets/") -> "assets/"
                    name.startsWith("lib/") -> "lib/"
                    name.startsWith("classes") && name.endsWith(".dex") -> "classes*.dex"
                    name == "resources.arsc" -> "resources.arsc"
                    name.startsWith("META-INF/") -> "META-INF/"
                    else -> "other"
                }
                val bytes = entry.compressedSize.coerceAtLeast(0L)
                buckets[bucket] = (buckets[bucket] ?: 0L) + bytes
                entries += name to bytes
            }
        }

        val total = apk.length()
        val compressedSum = buckets.values.sum()
        logger.lifecycle("checkApkBudget: ${apk.absolutePath}")
        logger.lifecycle("checkApkBudget: $variant APK %,d bytes (%.2f MiB) / budget %.2f MiB".format(
            total, total / 1024.0 / 1024.0, limitBytes / 1024.0 / 1024.0
        ))
        for ((bucket, bytes) in buckets) {
            logger.lifecycle(
                "  %-16s %10.2f MiB  %12d B".format(bucket, bytes / 1024.0 / 1024.0, bytes)
            )
        }
        // A debug APK assembled incrementally keeps the old central-directory offsets after a
        // large file is replaced or removed, so `total` can exceed the sum of the entries by many
        // megabytes ("holes"). Report it: the honest number for the gate is the file on disk,
        // but a clean :app:assemble* should collapse the holes back to zero.
        val nonEntry = total - compressedSum
        logger.lifecycle(
            "  %-16s %10.2f MiB  %12d B".format(
                "holes+footer", nonEntry / 1024.0 / 1024.0, nonEntry
            )
        )
        logger.lifecycle("  largest entries (compressed):")
        entries.sortedByDescending { it.second }.take(10).forEach { (name, bytes) ->
            logger.lifecycle("    %-52s %8.2f MiB".format(name, bytes / 1024.0 / 1024.0))
        }

        // Assets are the least predictable bucket: a new lexicon/model can add tens of MiB in one
        // commit while the APK stays under the size gate. Keep the accepted values in
        // tools/audit/apk-assets-baseline.txt; debug and release use separate keys because R8 can
        // strip packaged resources in release.
        val assetsBytes = buckets["assets/"] ?: 0L
        val assetsBaselineFile =
            rootProject.layout.projectDirectory.file("tools/audit/apk-assets-baseline.txt").asFile
        val assetsDeltaLimit = 2L * 1024 * 1024
        val assetsKey = if (isRelease) "assetsCompressedBytesRelease=" else "assetsCompressedBytes="
        val baselineAssets = if (assetsBaselineFile.isFile) {
            assetsBaselineFile.readLines()
                .firstOrNull { it.startsWith(assetsKey) }
                ?.substringAfter('=')
                ?.trim()
                ?.toLongOrNull()
        } else {
            null
        }
        if (baselineAssets == null) {
            logger.lifecycle(
                "checkApkBudget: no $variant assets baseline at ${assetsBaselineFile.path}; " +
                    "assets delta check skipped (add $assetsKey$assetsBytes)"
            )
        } else {
            val delta = assetsBytes - baselineAssets
            logger.lifecycle(
                "checkApkBudget: $variant assets %,d B vs baseline %,d B (delta %+,d B, limit %+,d B)".format(
                    assetsBytes, baselineAssets, delta, assetsDeltaLimit
                )
            )
            if (delta > assetsDeltaLimit) {
                // 2026-11-25 21:37 用户决定：体积/资产增长不再阻断构建，只提示。
                logger.lifecycle(
                    "checkApkBudget: WARN $variant assets grew by %,d B (> %+,d B reference). " +
                        "Not failing the build (hard gate removed 2026-11-25); " +
                        "update $assetsKey in tools/audit/apk-assets-baseline.txt when intentional.".format(
                            delta, assetsDeltaLimit
                        )
                )
            }
        }

        if (total > limitBytes) {
            // 2026-11-25 21:37 用户决定：体积不再作为硬门禁，只保留测量与提示（优先体验）。
            logger.lifecycle(
                "checkApkBudget: WARN $variant APK %,d bytes (%.2f MiB) exceeds the %.2f MiB " +
                    "reference size — not failing the build (hard gate removed 2026-11-25).".format(
                        total, total / 1024.0 / 1024.0, limitBytes / 1024.0 / 1024.0
                    )
            )
        }
    }
}
