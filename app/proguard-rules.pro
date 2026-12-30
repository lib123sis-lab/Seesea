# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# disable obfuscation
-dontobfuscate

# Keep JNI interface
-keep class org.fcitx.fcitx5.android.core.* { *; }
-keep class org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase {
    public <init>(...);
}

# Keep dependency magic
-keep class ** extends org.mechdancer.dependency.Component {
    int hashCode();
    boolean equals(java.lang.Object);
}

# remove kotlin null checks
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    static void checkNotNull(...);
    static void checkExpressionValueIsNotNull(...);
    static void checkNotNullExpressionValue(...);
    static void checkReturnedValueIsNotNull(...);
    static void checkFieldIsNotNull(...);
    static void checkParameterIsNotNull(...);
    static void checkNotNullParameter(...);
}

# Uncomment this to preserve the line number information for
# debugging stack traces.
-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# E2 R8 hardening: reflection and serialization entry points
# kotlinx.serialization uses generated companions looked up by name at runtime.
-keep class **$$serializer { *; }
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
# Backup/restore plan objects cross storage boundaries by field name.
-keep class org.fcitx.fcitx5.android.data.backup.** { *; }
# Theme descriptors are loaded by reflection in some theme packs.
-keep class org.fcitx.fcitx5.android.data.theme.**$Companion { *; }
# Native inference constructs Java objects and resolves runtime metadata by JNI.
# R8 can strip constructors even with -dontobfuscate (e.g. TensorInfo, NodeInfo).
-keep class ai.onnxruntime.** { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class org.fcitx.fcitx5.android.data.translation.HyNative** { *; }
# The signed-APK instrumented regression exercises both translation legs and cancellation.
-keep class org.fcitx.fcitx5.android.input.voice.DictationRoundTrip {
    public <init>(android.content.Context);
    public void start(...);
    public void close();
}

# These callbacks are exposed via weak references. The UI owner must keep them
# strongly reachable across GC, including before the first layout switch.
-keepclassmembers class org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent {
    *** localCandidateListener;
    *** emailChipListener;
    *** arithmeticChipListener;
}
-keepclassmembers class org.fcitx.fcitx5.android.input.preedit.PreeditComponent {
    *** localPreeditListener;
}
-keepclassmembers class org.fcitx.fcitx5.android.input.picker.SymbolArithmeticBar {
    *** listener;
}

# Static JNI symbols in libseesea_ink.
-keep class org.fcitx.fcitx5.android.input.handwriting.offline.HandwrittenModel { native <methods>; }

# Retain offline model entry points for signed APK instrumentation.
-keep class org.fcitx.fcitx5.android.input.voice.SpeechEditor { *; }
-keep class org.fcitx.fcitx5.android.input.handwriting.offline.InkConsensus { *; }
-keep class org.fcitx.fcitx5.android.input.handwriting.offline.NeuralModel { public *; }
-keep class org.fcitx.fcitx5.android.input.handwriting.offline.NeuralModel$Fused { public *; }
-keep class org.fcitx.fcitx5.android.input.handwriting.offline.HandwritingFusion { public *; }
-keep class org.fcitx.fcitx5.android.input.voice.DictationChoices { *; }

# Signed instrumentation exercises the production capture and commit chain.
-keep class org.fcitx.fcitx5.android.input.voice.VoiceWindow { private void start(...); private boolean current(); }
-keep class org.fcitx.fcitx5.android.input.voice.PendingVoiceDecoder { *; }
-keep class org.fcitx.fcitx5.android.input.voice.QwenVoiceDecoder { *; }
-keep interface org.fcitx.fcitx5.android.input.voice.OfflineVoiceDecoder { *; }
