pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
    }
}

@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // BlurView 4.0.0 的 aar 随仓库提供，离线构建不依赖 jitpack
        maven { url = uri("tools/apk-local-maven") }
        maven("https://jitpack.io") { content { includeGroup("com.github.Dimezis") } }
    }
}

rootProject.name = "fcitx5-android"


include(":lib:common", ":lib:lexicon", ":codegen", ":app", ":baselineprofile", ":macrobenchmark")
