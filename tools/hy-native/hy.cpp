// SPDX-License-Identifier: LGPL-2.1-or-later
#include "llama.h"
#include <atomic>
#include <cstdio>
#include <unistd.h>
#include <sys/stat.h>
#include <chrono>
#include <functional>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

// Calls except cancellation are serialized by HyNative.
namespace {
std::atomic<long long> canceled{0};
long long request;
bool stopped(void *) { return canceled.load() == request; }
bool progress(float, void *) { return !stopped(nullptr); }
struct Canceled {};
void check() { if (stopped(nullptr)) throw Canceled{}; }
using Partial = std::function<void(const std::string &)>;
// Byte-fallback tokens may split a scalar across several decode steps.
// Defer partial delivery until the last scalar is complete. Kotlin then
// strictly validates the entire prefix before notifying the UI.
bool complete(const std::string &s) {
    auto i = s.size();
    while (i && (static_cast<unsigned char>(s[i-1]) & 0xc0) == 0x80) --i;
    if (!i) return false;
    unsigned char lead = s[i-1];
    size_t expected = lead < 0x80 ? 1 : lead < 0xe0 ? 2 : lead < 0xf0 ? 3 : 4;
    return s.size() - i + 1 == expected;
}
struct Engine {
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model{nullptr, llama_model_free};
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx{nullptr, llama_free};
    std::string path;
    std::unique_ptr<FILE, decltype(&fclose)> source{nullptr, fclose};

    Engine(const std::string &file, int fd, int64_t offset) : path(file) {
        auto mp = llama_model_default_params();
        mp.n_gpu_layers = 0;
        mp.progress_callback = progress;
        if (fd >= 0) {
            struct stat st{};
#ifdef VOICE_EDIT_BYTES
            constexpr int64_t size = VOICE_EDIT_BYTES;
#else
            constexpr int64_t size = 398068896;
#endif
            if (offset < 0 || offset % 4 || fstat(fd, &st) || st.st_size < size || offset > st.st_size - size)
                throw std::runtime_error("Invalid model range");
            const int copy = dup(fd);
            if (copy < 0) throw std::runtime_error("Cannot duplicate model descriptor");
            source.reset(fdopen(copy, "rb"));
            if (!source) { close(copy); throw std::runtime_error("Cannot open model"); }
            if (fseeko(source.get(), offset, SEEK_SET)) throw std::runtime_error("Cannot seek model");
            mp.load_mode = LLAMA_LOAD_MODE_MMAP;
            model.reset(llama_model_load_from_file_ptr(source.get(), mp));
        } else {
            model.reset(llama_model_load_from_file(file.c_str(), mp));
        }
        check();
        if (!model) throw std::runtime_error("Cannot load Hy-MT2");
        auto cp = llama_context_default_params();
        cp.n_ctx = 1536;
        cp.n_batch = cp.n_ubatch = 128;
        cp.n_threads = cp.n_threads_batch = 3;
        cp.abort_callback = stopped;
        ctx.reset(llama_init_from_model(model.get(), cp));
        if (!ctx) throw std::runtime_error("Cannot allocate translation context");
    }

    std::string infer(const std::string &prompt, const Partial &partial) {
        auto vocab = llama_model_get_vocab(model.get());
        std::vector<llama_token> ids(1024);
        // Caller supplies all chat tags including BOS. Parse special tokens once.
        int n = llama_tokenize(vocab, prompt.data(), prompt.size(), ids.data(), ids.size(), false, true);
        if (n <= 0) throw std::invalid_argument("Outside translation token limit");
        llama_memory_clear(llama_get_memory(ctx.get()), true);
        auto decode = [&](llama_token *tokens, int size) {
            check();
            int status = llama_decode(ctx.get(), llama_batch_get_one(tokens, size));
            check();
            if (status) throw std::runtime_error("Translation decode failed");
        };
        for (int i=0; i<n; i+=128) decode(ids.data()+i, std::min(n-i, 128));
        std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
            llama_sampler_init_greedy(), llama_sampler_free);
        std::string out;
        using Clock = std::chrono::steady_clock;
        Clock::time_point next{};
        for (int i=0; i<512; ++i) {
            llama_token token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
            if (llama_vocab_is_eog(vocab, token)) return out;
            char buf[1024];
            int count = llama_token_to_piece(vocab, token, buf, sizeof(buf), 0, false);
            if (count <= 0) throw std::runtime_error("Unexpected translation token");
            out.append(buf, count);
            if (partial && complete(out) && Clock::now() >= next) {
                check();
                partial(out);
                next = Clock::now() + std::chrono::milliseconds(45);
            }
            decode(&token, 1);
        }
        throw std::invalid_argument("Translation exceeds output limit");
    }
};
std::unique_ptr<Engine> engine;
std::string run(const std::string &path, const std::string &prompt, const Partial &partial = {}, int fd = -1, int64_t offset = 0) {
    check();
    static const bool init = [] {
#ifndef HY_CLI
        llama_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
#endif
        llama_backend_init();
        return true;
    }();
    if (engine && engine->path != path) engine.reset();
    if (!engine) engine = std::make_unique<Engine>(path, fd, offset);
    return engine->infer(prompt, partial);
}
}

#ifdef HY_CLI
#include <iostream>
int main(int argc, char** argv) {
    const bool bench = argc == 3 && std::string(argv[2]) == "--bench";
    if (!bench && argc != 2) return 1;
    std::string line;
    request = 1;
    while (std::getline(std::cin, line)) {
        if (!bench) {
            std::cout << run(argv[1], line) << std::endl;
            continue;
        }
        // One record per line. Unit separators preserve multiline prompts.
        for (auto &ch : line) if (ch == 31) ch = '\n';
        const auto start = std::chrono::steady_clock::now();
        std::string result;
        try {
            result = run(argv[1], line);
        } catch (const std::exception &e) {
            result = std::string("ERROR ") + e.what();
            engine.reset();
        }
        const auto elapsed = std::chrono::steady_clock::now() - start;
        for (auto &ch : result) if (ch == '\n' || ch == '\r') ch = 31;
        std::cout << std::chrono::duration_cast<std::chrono::milliseconds>(elapsed).count()
                  << '\t' << result << std::endl;
    }
    engine.reset();
}
#else
#include <jni.h>
#ifdef VOICE_EDIT_BYTES
#define JNI_METHOD(fn) Java_org_fcitx_fcitx5_android_input_voice_SpeechEditNative_##fn
#else
#define JNI_METHOD(fn) Java_org_fcitx_fcitx5_android_data_translation_HyNative_##fn
#endif
static std::string bytes(JNIEnv* env, jbyteArray data) {
    std::string s(env->GetArrayLength(data), 0);
    env->GetByteArrayRegion(data, 0, s.size(), reinterpret_cast<jbyte *>(s.data()));
    return s;
}
extern "C" JNIEXPORT jbyteArray JNICALL JNI_METHOD(infer)(
        JNIEnv* env, jobject receiver, jbyteArray prompt, jlong ticket, jint fd, jlong offset) {
    request = ticket;
    struct PendingException {};
    jclass cls = env->GetObjectClass(receiver);
    if (!cls) return nullptr;
    auto publish = env->GetMethodID(cls, "publish", "([B)V");
    if (!publish) return nullptr;
    try {
        if (fd < 0) throw std::runtime_error("Missing model descriptor");
        auto text = run("verified-hy-asset", bytes(env, prompt), [&](const std::string &prefix) {
            auto data = env->NewByteArray(prefix.size());
            if (!data) throw PendingException{};
            env->SetByteArrayRegion(data, 0, prefix.size(), reinterpret_cast<const jbyte *>(prefix.data()));
            if (!env->ExceptionCheck()) env->CallVoidMethod(receiver, publish, data);
            env->DeleteLocalRef(data);
            if (env->ExceptionCheck()) throw PendingException{};
        }, fd, offset);
        auto result = env->NewByteArray(text.size());
        if (result) env->SetByteArrayRegion(result, 0, text.size(), reinterpret_cast<const jbyte *>(text.data()));
        return result;
    } catch (const PendingException &) {
        return nullptr;
    } catch (const Canceled &) {
        engine.reset();
        env->ThrowNew(env->FindClass("java/util/concurrent/CancellationException"), "Translation canceled");
    } catch (const std::invalid_argument &e) {
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), e.what());
    } catch (...) {
        engine.reset();
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), "Translation unavailable");
    }
    return nullptr;
}
extern "C" JNIEXPORT void JNICALL JNI_METHOD(stop)(JNIEnv*, jobject, jlong ticket) {
    canceled.store(ticket);
}
extern "C" JNIEXPORT void JNICALL JNI_METHOD(unload)(JNIEnv*, jobject) {
    engine.reset();
}
#endif
