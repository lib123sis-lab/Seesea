/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import com.k2fsa.sherpa.onnx.VersionInfo
import timber.log.Timber

/**
 * Raised when the native voice engine cannot be used at all.
 *
 * Kept apart from [VoiceModelMissingException]: missing files can be fixed from settings, a broken
 * native runtime cannot.
 */
internal class VoiceEngineLoadException(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/** SenseVoiceSmall uses sherpa's statically linked runtime. Probe that JNI and its model classes. */
internal object VoiceEngineReport {
    /** Version of app/libs/sherpa-onnx-classes-*.jar. The JNI reports its own version. */
    const val CLASSES_VERSION = "2.0.4"

    private const val OK = "ok"

    data class Snapshot(
        val jniResult: String,
        val sherpaVersion: String?,
        val qnnConfigPresent: Boolean,
        val senseVoiceConfigPresent: Boolean,
    ) {
        val ok: Boolean
            get() = jniResult == OK && sherpaVersion == CLASSES_VERSION &&
                qnnConfigPresent && senseVoiceConfigPresent

        val summary: String
            get() = buildString {
                append("jni=").append(jniResult)
                append(" sherpa=").append(sherpaVersion ?: "?")
                append(" classes=").append(CLASSES_VERSION)
                append(" qnn=").append(qnnConfigPresent)
                append(" senseVoice=").append(senseVoiceConfigPresent)
                append(" ok=").append(ok)
            }

        /** Human-readable reason when [ok] is false; "ok" otherwise. */
        fun reason(): String {
            val parts = buildList {
                if (jniResult != OK) add(jniResult)
                if (jniResult == OK && sherpaVersion != CLASSES_VERSION) {
                    add("version mismatch sherpa=${sherpaVersion ?: "?"} (expected $CLASSES_VERSION)")
                }
                if (!qnnConfigPresent) {
                    add("QnnConfig missing: the sherpa classes jar does not match the JNI library")
                }
                if (!senseVoiceConfigPresent) add("OfflineSenseVoiceModelConfig missing from sherpa classes jar")
            }
            return if (parts.isEmpty()) OK else parts.joinToString("; ")
        }
    }

    private var cachedSnapshot: Snapshot? = null

    @Synchronized
    fun snapshot(): Snapshot = cachedSnapshot ?: probe().also {
        Timber.i("voiceEngine=%s", it.summary)
        cachedSnapshot = it
    }

    /** Forgets the cached JNI/class results so a retry re-runs both probes. */
    @Synchronized
    fun invalidate() {
        cachedSnapshot = null
    }

    private fun hasClass(name: String): Boolean = runCatching {
        Class.forName("com.k2fsa.sherpa.onnx.$name", false, VoiceEngineReport::class.java.classLoader)
    }.isSuccess

    // This APK ships only ARM64 sherpa. The ORT constructor faults under the x86
    // native bridge before System.loadLibrary can throw a catchable LinkageError.
    internal fun translatedArm(primaryAbi: String?): Boolean =
        primaryAbi == "x86_64" || primaryAbi == "x86"

    fun usesArmTranslation(): Boolean = translatedArm(android.os.Build.SUPPORTED_ABIS?.firstOrNull())

    private fun probe(): Snapshot {
        val qnn = hasClass("QnnConfig")
        val senseVoice = hasClass("OfflineSenseVoiceModelConfig")
        if (usesArmTranslation()) {
            return Snapshot("ARM64 voice runtime unavailable under x86 translation", null, qnn, senseVoice)
        }
        return try {
            // Surface a linker error before initializing VersionInfo or OfflineRecognizer.
            System.loadLibrary("sherpa-onnx-jni")
            Snapshot(OK, VersionInfo.version.removePrefix("v"), qnn, senseVoice)
        } catch (error: Throwable) {
            Snapshot(describe(error), null, qnn, senseVoice)
        }
    }

    /** Compact "Class: message" text for a LinkageError; also used for UI details. */
    fun describe(error: Throwable): String {
        val cause = error.cause ?: error
        val detail = cause.message?.trim()?.take(160)
        return buildString {
            append(cause.javaClass.simpleName)
            if (cause !== error && cause.javaClass != error.javaClass) {
                append(" / ").append(error.javaClass.simpleName)
            }
            if (!detail.isNullOrEmpty()) append(": ").append(detail)
        }
    }

}
