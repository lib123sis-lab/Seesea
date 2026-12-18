// SPDX-License-Identifier: LGPL-2.1-or-later
// Standalone JNI binding for the C2 pinned-correction store.
//
// This library is deliberately tiny and links nothing but libc/libc++: the
// engine libraries are not touched, so a regression here cannot take the IME
// down the way a mis-built libIMEPinyin could. Java treats it as optional.
#include <jni.h>

#include <mutex>
#include <string>
#include <vector>

#include "correction/native_pinned_store.h"

namespace {
std::mutex &guard() {
    static std::mutex value;
    return value;
}

std::string toStd(JNIEnv *env, jstring value) {
    if (!value) return {};
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

jboolean pinImpl(JNIEnv *env, jstring directory, jstring key, bool pin) {
    const auto dir = toStd(env, directory);
    const auto text = toStd(env, key);
    if (dir.empty() || text.empty()) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(guard());
    fcitx::android::correction::NativePinnedStore store(dir);
    std::string error;
    if (!store.load(error)) return JNI_FALSE;
    const bool ok = pin ? store.pin(text, error) : store.unpin(text, error);
    return ok ? JNI_TRUE : JNI_FALSE;
}
} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_org_fcitx_fcitx5_android_input_learning_NativePinnedStore_pin(
    JNIEnv *env, jclass, jstring directory, jstring key) {
    return pinImpl(env, directory, key, true);
}

JNIEXPORT jboolean JNICALL
Java_org_fcitx_fcitx5_android_input_learning_NativePinnedStore_unpin(
    JNIEnv *env, jclass, jstring directory, jstring key) {
    return pinImpl(env, directory, key, false);
}

JNIEXPORT jboolean JNICALL
Java_org_fcitx_fcitx5_android_input_learning_NativePinnedStore_pinned(
    JNIEnv *env, jclass, jstring directory, jstring key) {
    const auto dir = toStd(env, directory);
    const auto text = toStd(env, key);
    if (dir.empty() || text.empty()) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(guard());
    fcitx::android::correction::NativePinnedStore store(dir);
    std::string error;
    if (!store.load(error)) return JNI_FALSE;
    return store.contains(text) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jobjectArray JNICALL
Java_org_fcitx_fcitx5_android_input_learning_NativePinnedStore_keys(
    JNIEnv *env, jclass, jstring directory) {
    const auto dir = toStd(env, directory);
    std::vector<std::string> keys;
    if (!dir.empty()) {
        std::lock_guard<std::mutex> lock(guard());
        fcitx::android::correction::NativePinnedStore store(dir);
        std::string error;
        if (store.load(error)) keys = store.keys();
    }
    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray out = env->NewObjectArray(static_cast<jsize>(keys.size()), stringClass, nullptr);
    for (jsize i = 0; i < static_cast<jsize>(keys.size()); ++i) {
        env->SetObjectArrayElement(out, i, env->NewStringUTF(keys[i].c_str()));
    }
    return out;
}

} // extern "C"
