// SPDX-License-Identifier: LGPL-2.1-or-later
#include <jni.h>
#include <android/asset_manager_jni.h>
#include <cmath>
#include <memory>
#include "net.h"

#define JNI_ENTRY(name) Java_org_fcitx_fcitx5_android_input_handwriting_offline_HandwrittenModel_##name

// Each handle is confined to the existing recognition worker and its release queue.
extern "C" JNIEXPORT jlong JNICALL JNI_ENTRY(create)(JNIEnv* env, jclass, jobject assets) {
    auto mgr = AAssetManager_fromJava(env, assets);
    if (!mgr) return 0;
    try {
        auto net = std::make_unique<ncnn::Net>();
        net->opt.num_threads = 2;
        if (net->load_param(mgr, "handwriting/handwritten/model.ncnn.param") ||
            net->load_model(mgr, "handwriting/handwritten/model.ncnn.bin")) return 0;
        return reinterpret_cast<jlong>(net.release());
    } catch (...) { return 0; }
}

extern "C" JNIEXPORT jintArray JNICALL JNI_ENTRY(rank)(JNIEnv* env, jclass, jlong handle, jfloatArray pixels) {
    if (!handle || !pixels || env->GetArrayLength(pixels) != 4096) return nullptr;
    try {
        ncnn::Mat input(64, 64, 1);
        if (input.empty()) return nullptr;
        env->GetFloatArrayRegion(pixels, 0, 4096, static_cast<float*>(input.data));
        if (env->ExceptionCheck()) return nullptr;
        auto ex = reinterpret_cast<ncnn::Net*>(handle)->create_extractor();
        ncnn::Mat scores;
        if (ex.input("in0", input) || ex.extract("out0", scores) ||
            scores.dims != 1 || scores.w != 3755 || scores.elemsize != sizeof(float)) return nullptr;
        jint ids[] = {-1, -1};
        for (int i = 0; i < scores.w; ++i) {
            if (!std::isfinite(scores[i])) return nullptr;
            if (ids[0] < 0 || scores[i] > scores[ids[0]]) {
                ids[1] = ids[0];
                ids[0] = i;
            } else if (ids[1] < 0 || scores[i] > scores[ids[1]]) ids[1] = i;
        }
        // Top-two logit margin, in thousandths. Avoid a 3755-class copy to Java.
        float delta = scores[ids[0]] - scores[ids[1]];
        jint ranked[] = {ids[0], ids[1], static_cast<jint>(std::fmin(delta, 100.f) * 1000.f)};
        auto output = env->NewIntArray(3);
        if (output) env->SetIntArrayRegion(output, 0, 3, ranked);
        return output;
    } catch (...) { return nullptr; }
}

extern "C" JNIEXPORT void JNICALL JNI_ENTRY(destroy)(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<ncnn::Net*>(handle);
}
