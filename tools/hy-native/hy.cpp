// SPDX-License-Identifier: LGPL-2.1-or-later
#include "llama.h"
#include "ggml-cpu.h"
#include <algorithm>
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
#ifndef VOICE_EDIT_BYTES
// CPU-only model with no backend sampler. Match llama_sampler_greedy_apply
// exactly, including first-index ties and unordered floating-point values.
// Avoid constructing one llama_token_data per vocabulary entry on every step.
llama_token greedy(const float *logits, int count) {
    if (!logits || count <= 0) throw std::runtime_error("Missing translation logits");
    llama_token best = 0;
    for (llama_token i = 1; i < count; ++i)
        if (logits[i] > logits[best]) best = i;
    return best;
}
#endif

struct Engine {
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model{nullptr, llama_model_free};
#ifndef VOICE_EDIT_BYTES
    // Destroy the context before joining its workers, including on cancellation.
    std::unique_ptr<ggml_threadpool, decltype(&ggml_threadpool_free)> workers{nullptr, ggml_threadpool_free};
#endif
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx{nullptr, llama_free};
    std::string path;
    bool compact = false;
    int threads = 3;
    using Clock = std::chrono::steady_clock;
    Clock::time_point throttleUntil{};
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
#ifdef VOICE_EDIT_BYTES
        allocate(false);
#endif
    }

    void allocate(bool small, int parallelism = 3) {
        ctx.reset();
#ifndef VOICE_EDIT_BYTES
        workers.reset();
#endif
        auto cp = llama_context_default_params();
        cp.n_ctx = small ? 768 : 1536;
        cp.n_batch = cp.n_ubatch = small ? 32 : 128;
        compact = small;
        // Only the final prompt token or the current generation step needs logits.
        if (small) cp.n_outputs_max = 1;
        threads = small ? std::clamp(parallelism, 3, 5) : 3;
        cp.n_threads = cp.n_threads_batch = threads;
        cp.abort_callback = stopped;
        ctx.reset(llama_init_from_model(model.get(), cp));
        if (!ctx) throw std::runtime_error("Cannot allocate translation context");
#ifndef VOICE_EDIT_BYTES
        if (small) {
            // Without a pool ggml starts and joins workers for every output token.
            // Helper threads sleep between graphs and leave with this model.
            auto params = ggml_threadpool_params_default(cp.n_threads);
            params.poll = 0;
            workers.reset(ggml_threadpool_new(&params));
            if (workers) llama_attach_threadpool(ctx.get(), workers.get(), nullptr);
        }
#endif
    }

    std::string infer(const std::string &prompt, const Partial &partial, int parallelism) {
        auto vocab = llama_model_get_vocab(model.get());
        std::vector<llama_token> ids(1024);
        // Caller supplies all chat tags including BOS. Parse special tokens once.
        int n = llama_tokenize(vocab, prompt.data(), prompt.size(), ids.data(), ids.size(), false, true);
        if (n <= 0) throw std::invalid_argument("Outside translation token limit");
        // Reserve all 512 response tokens. Long requests and general translation
        // retain their original context, batching, and full prompt processing.
        int fixed = 0;
        llama_token prefix[32];
        std::vector<uint8_t> *snapshot = nullptr;
#ifndef VOICE_EDIT_BYTES
        // One immutable APK model per process. Keep just the two public instructions
        // across service rebinds, never the model, prompt text, or a user's KV.
        static constexpr const char *instructions[] = {
            "<｜hy_begin▁of▁sentence｜><｜hy_User｜>只译成英文：\n",
            "<｜hy_begin▁of▁sentence｜><｜hy_User｜>只译成自然简洁的中文：\n"
        };
        static std::vector<uint8_t> states[2];
        if (n <= 256) {
            for (int i = 0; i < 2; ++i) {
                const auto *head = instructions[i];
                if (prompt.rfind(head, 0) != 0) continue;
                const auto length = std::char_traits<char>::length(head);
                const int k = llama_tokenize(vocab, head, length, prefix, 32, false, true);
                if (k > 0 && k < n && std::equal(prefix, prefix+k, ids.begin())) {
                    fixed = k;
                    snapshot = &states[i];
                }
                break;
            }
        }
#endif
        // Resize the sleeping pool only at an utterance boundary. A power/thermal
        // downgrade applies to the next leg even when the model is still resident.
        if (!ctx || (compact && !fixed) || (fixed && threads != parallelism))
            allocate(fixed != 0, parallelism);
        // The decoder uses spin barriers. On a busy or asymmetric CPU one descheduled
        // helper can stall every token. Use the original worker count for the rest of
        // this request and the next leg if we observe that stall, without regenerating
        // tokens or changing the sampler, model or context.
        bool expanded = compact && threads > 3 && Clock::now() >= throttleUntil;
        if (compact && threads > 3)
            llama_set_n_threads(ctx.get(), expanded ? threads : 3, expanded ? threads : 3);
        auto mem = llama_get_memory(ctx.get());
        llama_memory_clear(mem, true);
        struct ClearVoice {
            llama_memory_t mem;
            ~ClearVoice() { if (mem) llama_memory_clear(mem, true); }
        } clearVoice{fixed ? mem : nullptr};
        auto decode = [&](llama_token *tokens, int size, bool sample = true) {
            check();
            auto batch = llama_batch_get_one(tokens, size);
            int8_t noLogits[128]{};
            if (!sample) batch.logits = noLogits;
            int status = llama_decode(ctx.get(), batch);
            check();
            if (status) throw std::runtime_error("Translation decode failed");
        };
        if (snapshot) {
            auto &instructionState = *snapshot;
            // Snapshot only separately decoded, compile-time instruction tokens.
            // No user token has entered this context when the snapshot is taken.
            if (!instructionState.empty() &&
                (llama_state_seq_set_data(ctx.get(), instructionState.data(),
                     instructionState.size(), 0) != instructionState.size() ||
                 llama_memory_seq_pos_max(mem, 0) != fixed-1)) {
                instructionState.clear();
                llama_memory_clear(mem, true);
            }
            if (instructionState.empty()) {
                decode(prefix, fixed, false);
                const auto size = llama_state_seq_get_size(ctx.get(), 0);
                if (size > 0 && size <= 1024 * 1024) {
                    std::vector<uint8_t> state(size);
                    if (llama_state_seq_get_data(ctx.get(), state.data(), size, 0) == size)
                        instructionState.swap(state);
                }
            }
        }
        const int batch = compact ? 32 : 128;
        for (int i=fixed; i<n; i+=batch)
            decode(ids.data()+i, std::min(n-i, batch), !fixed || i+batch >= n);
#ifdef VOICE_EDIT_BYTES
        std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
            llama_sampler_init_greedy(), llama_sampler_free);
#else
        const int vocabSize = llama_vocab_n_tokens(vocab);
#endif
        std::string out;

        Clock::time_point next{};
        for (int i=0; i<512; ++i) {
#ifdef VOICE_EDIT_BYTES
            llama_token token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
#else
            llama_token token = greedy(llama_get_logits_ith(ctx.get(), -1), vocabSize);
#endif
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
            const auto before = expanded ? Clock::now() : Clock::time_point{};
            decode(&token, 1);
            if (expanded && Clock::now() - before >= std::chrono::milliseconds(100)) {
                expanded = false;
                throttleUntil = Clock::now() + std::chrono::seconds(15);
                llama_set_n_threads(ctx.get(), 3, 3);
            }
        }
        throw std::invalid_argument("Translation exceeds output limit");
    }
};
std::unique_ptr<Engine> engine;
std::string run(const std::string &path, const std::string &prompt, const Partial &partial = {},
                int fd = -1, int64_t offset = 0, int parallelism = 3) {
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
    return engine->infer(prompt, partial, parallelism);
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
        JNIEnv* env, jobject receiver, jbyteArray prompt, jlong ticket, jint fd, jlong offset
#ifndef VOICE_EDIT_BYTES
        , jint parallelism
#endif
        ) {
#ifdef VOICE_EDIT_BYTES
    constexpr int parallelism = 3;
#endif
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
        }, fd, offset, parallelism);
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
