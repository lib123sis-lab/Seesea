/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice

import android.content.Context
import timber.log.Timber
import java.io.File

/**
 * Raised when the native voice engine cannot be used at all.
 *
 * Kept apart from [VoiceModelMissingException]: missing files can be fixed from settings, a broken
 * native runtime cannot.
 */
internal class VoiceEngineLoadException(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/**
 * Three-way version report for the voice stack: the sherpa JNI library, the sherpa Java classes
 * and the ONNX Runtime shared object the JNI library was linked against.
 *
 * The 2026-11 voice crash chain was a side-load mismatch: the JNI library wanted
 * `libonnxrt117xx.so`, the Java classes jar had no `QnnConfig`, and the panel reported all of it
 * as "model not compatible". This object makes each fact visible in logcat and in the diagnostics
 * export, and lets [VoiceWindow] refuse to enter the native path when the report is not
 * [Snapshot.ok].
 *
 * Versions are build-time constants: the packaged `.so` files carry no readable version marker and
 * the classes jars have no manifest entry, so the report states what the build shipped instead of
 * guessing from the device. The runtime part (JNI load result, `libonnxrt117xx.so` presence,
 * `QnnConfig` presence) is probed for real.
 */
internal object VoiceEngineReport {

    /** Version of `app/libs/sherpa-onnx-classes-*.jar` and `libsherpa-onnx-jni.so`. */
    const val SHERPA_VERSION = "1.12.15"

    /** ONNX Runtime version the sherpa JNI was patched to link against. */
    const val ORT_VERSION = "1.17.1"

    /** Renamed ONNX Runtime library that `libsherpa-onnx-jni.so` declares in DT_NEEDED. */
    const val ORT_LIBRARY = "libonnxrt117xx.so"

    /** Version of the sherpa Java classes jar; must match [SHERPA_VERSION]. */
    const val CLASSES_VERSION = "1.12.15"

    private const val OK = "ok"
    private const val QNN_CONFIG_CLASS = "com.k2fsa.sherpa.onnx.QnnConfig"

    data class Snapshot(
        val jniResult: String,
        val sherpaVersion: String?,
        val classesVersion: String?,
        val ortVersion: String?,
        val ortLibrary: String,
        val ortLibraryPresent: Boolean,
        val qnnConfigPresent: Boolean,
    ) {

        val versionsMatch: Boolean
            get() = sherpaVersion == SHERPA_VERSION &&
                classesVersion == CLASSES_VERSION &&
                ortVersion == ORT_VERSION

        val ok: Boolean
            get() = jniResult == OK && versionsMatch && ortLibraryPresent && qnnConfigPresent

        /** One-line form used by logcat and the diagnostics export. */
        val summary: String
            get() = buildString {
                append("jni=").append(jniResult)
                append(" sherpa=").append(sherpaVersion ?: "?")
                append(" classes=").append(classesVersion ?: "?")
                append(" ort=").append(ortVersion ?: "?")
                append(" ortLib=").append(ortLibrary)
                    .append(if (ortLibraryPresent) "(present)" else "(missing)")
                append(" qnn=").append(qnnConfigPresent)
                append(" ok=").append(ok)
            }

        /** Human-readable reason when [ok] is false; "ok" otherwise. */
        fun reason(): String {
            val parts = buildList {
                if (jniResult != OK) add(jniResult)
                if (!versionsMatch) {
                    add(
                        "version mismatch sherpa=${sherpaVersion ?: "?"} " +
                            "classes=${classesVersion ?: "?"} ort=${ortVersion ?: "?"} " +
                            "(expected $SHERPA_VERSION / $CLASSES_VERSION / $ORT_VERSION)"
                    )
                }
                if (!ortLibraryPresent) {
                    add("$ortLibrary missing from the native library directory")
                }
                if (!qnnConfigPresent) {
                    add("QnnConfig missing: the sherpa classes jar does not match the JNI library")
                }
            }
            return if (parts.isEmpty()) OK else parts.joinToString("; ")
        }
    }

    @Volatile
    private var cachedJni: String? = null

    @Volatile
    private var cachedQnn: Boolean? = null

    /**
     * Full snapshot cache. [snapshot] used to re-probe the native library directory and the class
     * loader on every call, and [VoiceWindow.prepareModel] calls it on the main thread before every
     * recording; a slow or failing probe there shows up as a frozen panel, not a crash report.
     */
    @Volatile
    private var cachedSnapshot: Snapshot? = null

    /**
     * Probes the native stack and the packaged configuration.
     *
     * [context] lets the ONNX Runtime check use the app's real native library directory; without
     * it only `java.library.path` is inspected, which on Android normally does not contain the
     * packaged `.so` files. Callers that only need the JNI result (such as [VoiceJniProbe]) can
     * pass null.
     */
    fun snapshot(context: Context? = null): Snapshot {
        // Only real contexts may be cached: [VoiceJniProbe] calls this without one, and that
        // narrower probe reports the packaged ONNX Runtime as missing. Caching it would make the
        // panel declare a perfectly working engine unusable for the rest of the process.
        if (context != null) cachedSnapshot?.let { return it }
        val value = inspectPackagedEngine(context, jniResult())
        Timber.i("voiceEngine=%s", value.summary)
        if (context != null) cachedSnapshot = value
        return value
    }

    /** Forgets the cached JNI/class results so a retry re-runs both probes. */
    @Synchronized
    fun invalidate() {
        cachedJni = null
        cachedQnn = null
        cachedSnapshot = null
    }

    /** Export packaged details and any result already recorded by the voice feature. */
    fun diagnosticsSnapshot(context: Context): Snapshot =
        cachedSnapshot ?: inspectPackagedEngine(context, cachedJni ?: "not probed")

    private fun inspectPackagedEngine(context: Context?, jni: String): Snapshot =
        Snapshot(
            jniResult = jni,
            sherpaVersion = SHERPA_VERSION,
            classesVersion = CLASSES_VERSION,
            ortVersion = ORT_VERSION,
            ortLibrary = ORT_LIBRARY,
            ortLibraryPresent = nativeLibraryDirectories(context)
                .any { dir -> File(dir, ORT_LIBRARY).isFile },
            qnnConfigPresent = qnnConfigPresent(),
        )

    @Synchronized
    private fun jniResult(): String = cachedJni ?: loadJni().also { cachedJni = it }

    @Synchronized
    private fun qnnConfigPresent(): Boolean = cachedQnn ?: runCatching {
        Class.forName(QNN_CONFIG_CLASS, false, VoiceEngineReport::class.java.classLoader)
    }.isSuccess.also { cachedQnn = it }

    // This APK ships only ARM64 sherpa. The ORT constructor faults under the x86
    // native bridge before System.loadLibrary can throw a catchable LinkageError.
    internal fun translatedArm(primaryAbi: String?): Boolean =
        primaryAbi == "x86_64" || primaryAbi == "x86"

    fun usesArmTranslation(): Boolean = translatedArm(android.os.Build.SUPPORTED_ABIS?.firstOrNull())

    private fun loadJni(): String = try {
        if (usesArmTranslation()) "ARM64 voice runtime unavailable under x86 translation"
        else {
            System.loadLibrary("sherpa-onnx-jni")
            OK
        }
    } catch (error: Throwable) {
        // LinkageError is the expected shape, but a rejected load can also surface as
        // SecurityException or ExceptionInInitializerError; all of them mean "engine unusable".
        describe(error)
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

    internal fun nativeLibraryDirectories(context: Context? = null): List<String> = buildList {
        addAll(
            System.getProperty("java.library.path").orEmpty()
                .split(File.pathSeparatorChar)
                .filter { it.isNotBlank() }
        )
        context?.applicationInfo?.nativeLibraryDir
            ?.takeIf { it.isNotBlank() }
            ?.let { add(it) }
    }.distinct()

}
