plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "org.fcitx.fcitx5.android.macrobenchmark"
    compileSdk = 35
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
    defaultConfig {
        minSdk = 28
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes.create("benchmarkRelease") {
        signingConfig = signingConfigs.getByName("debug")
        matchingFallbacks += "release"
    }
    sourceSets.getByName("main").java.srcDir("../performance-shared/src/main/java")
}

androidComponents.beforeVariants {
    it.enable = it.buildType == "benchmarkRelease"
}

dependencies {
    implementation(libs.androidx.benchmark.macro)
    implementation(libs.androidx.test.runner)
    implementation(libs.junit)
}

tasks.register("connectedBenchmarkAndroidTest") {
    dependsOn("connectedBenchmarkReleaseAndroidTest")
}
