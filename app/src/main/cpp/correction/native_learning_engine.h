// SPDX-License-Identifier: LGPL-2.1-or-later
#ifndef FCITX5_ANDROID_NATIVE_LEARNING_ENGINE_H
#define FCITX5_ANDROID_NATIVE_LEARNING_ENGINE_H
#include "native_learning_generation.h"
#include <libime/pinyin/pinyincontext.h>
#include <libime/pinyin/pinyinime.h>
#include <memory>

namespace fcitx::android::correction {
enum class NativeSelectionSource { PinyinModel, ProtectedExtra };

struct NativeLearningReceipt {
    NativeLearningGeneration::Epoch epoch{};
    std::uint64_t id = 0;
    std::string query;
    std::string word;
    bool automaticEligible = false;
};

// Actual libime model adapter, not a shadow score or candidate text reorder.
// Owner must invalidate old generations before verified personal-file restore,
// seal/rebase after trusted out-of-band writes, and guarantee all input contexts
// are quiescent before construction/withdrawal. No JNI/editor access here.
class NativeLearningEngine {
public:
    using Publisher = NativeLearningGeneration::Publisher;
    NativeLearningEngine(libime::PinyinIME &ime,
                         std::unique_ptr<NativeLearningGeneration> generation,
                         Publisher publish, std::function<bool()> quiescent)
        : ime_(ime), generation_(std::move(generation)),
          publish_(std::move(publish)), quiescent_(std::move(quiescent)) {
        if (!generation_ || !publish_ || !quiescent_ || !quiescent_())
            throw std::invalid_argument("native learning owner requires an idle verified generation");
        apply(generation_->render());
    }

    NativeLearningEngine(const NativeLearningEngine &) = delete;
    NativeLearningEngine &operator=(const NativeLearningEngine &) = delete;
    NativeLearningEngine(NativeLearningEngine &&) = delete;
    NativeLearningEngine &operator=(NativeLearningEngine &&) = delete;

    NativeLearningReceipt learn(libime::PinyinContext &context, NativeSelectionSource source) {
        ensureReady();
        if (context.ime() != &ime_ || !context.selected())
            throw std::invalid_argument("native selection is not owned or complete");
        NativeLearningReceipt receipt;
        receipt.epoch = generation_->epoch();
        receipt.word = context.sentence();
        for (unsigned char c : context.userInput()) {
            if (c == '\'' || c == ' ') continue;
            receipt.query.push_back(static_cast<char>(c));
        }
        const auto plan = context.learningPlan();
        receipt.automaticEligible = source == NativeSelectionSource::PinyinModel && plan.automaticCorrectionEligible &&
            !context.useShuangpin() && eligibleQuery(receipt.query) && eligibleWord(receipt.word);
        // A non-pinyin selection can intentionally produce NO learning at all.
        // Never fabricate a retractable learning receipt for such a commit.
        if (plan.historyWords.empty() && plan.dictionaryWord.empty()) {
            context.learn();
            receipt.automaticEligible = false;
            return receipt;
        }
        NativeLearningIntent intent{0, plan.historyWords, {}, plan.historyOnlyIfDictionaryExisted};
        if (!plan.dictionaryWord.empty())
            intent.additions.push_back({plan.dictionaryPinyin, plan.dictionaryWord, plan.dictionaryCost});
        for (const auto &reference : plan.dictionaryReferences)
            intent.references.push_back({reference.pinyin, reference.word, reference.cost});
        intent.retractable = receipt.automaticEligible;
        try {
            receipt.id = generation_->record(std::move(intent), publish_);
            context.learn(); // The unchanged upstream learning path.
        } catch (...) {
            // A caller must not serve a receipt for failed/partial native learn,
            // nor fall back to untracked learning under an authoritative journal.
            paused_ = true;
            throw;
        }
        return receipt;
    }

    bool withdraw(const NativeLearningGeneration::Epoch &epoch,
                  const std::vector<std::uint64_t> &receipts) {
        ensureReady();
        if (!quiescent_()) return false; // Defer; never invalidate active native candidate objects.
        try {
            if (!generation_->retract(epoch, receipts, publish_)) return false;
            apply(generation_->render()); // Durable authority precedes live publication.
            return true;
        } catch (...) { paused_ = true; throw; }
    }

    void save() {
        ensureReady();
        try {
            if (!equivalent(capture(ime_), generation_->render()))
                throw std::logic_error("untracked native learning mutation; seal required");
            publish_(*generation_);
        } catch (...) { paused_ = true; throw; }
    }
    bool paused() const { return paused_; }

    static NativeLearningSnapshot capture(libime::PinyinIME &ime) {
        std::ostringstream history, dictionary;
        ime.model()->save(history);
        ime.dict()->save(libime::PinyinDictionary::UserDict, dictionary, libime::PinyinDictFormat::Binary);
        return {history.str(), dictionary.str()};
    }
    static bool equivalent(const NativeLearningSnapshot &a, const NativeLearningSnapshot &b) {
        return a.history == b.history && lexicalState(a.dictionary) == lexicalState(b.dictionary);
    }

private:
    static std::vector<std::pair<std::string, std::uint32_t>> lexicalState(const std::string &bytes) {
        libime::PinyinDictionary dictionary;
        std::istringstream input(bytes);
        dictionary.load(libime::PinyinDictionary::UserDict, input, libime::PinyinDictFormat::Binary);
        std::vector<std::pair<std::string, std::uint32_t>> values;
        const auto &trie = *dictionary.trie(libime::PinyinDictionary::UserDict);
        std::string key;
        trie.foreach([&](float cost, std::size_t length, libime::PinyinTrie::position_type position) {
            trie.suffix(key, length, position);
            std::uint32_t bits;
            std::memcpy(&bits, &cost, sizeof(bits));
            values.emplace_back(key, bits);
            return true;
        });
        std::sort(values.begin(), values.end());
        return values;
    }
    static bool eligibleQuery(const std::string &query) {
        return !query.empty() && query.size() <= 64 &&
            std::all_of(query.begin(), query.end(), [](unsigned char c) { return c >= 'a' && c <= 'z'; });
    }
    static bool eligibleWord(const std::string &word) {
        if (word.empty() || word.size() > 48 || !fcitx::utf8::validate(word)) return false;
        // Same conservative 1..16 basic Han scope as current Java C2 evidence.
        // Broader scripts need explicit editor/evidence support first.
        for (std::size_t i = 0; i < word.size();) {
            const auto value = fcitx::utf8::getChar(word.begin() + i, word.end());
            if (value < 0x4e00 || value > 0x9fff) return false;
            i += 3;
        }
        return true;
    }
    void apply(const NativeLearningSnapshot &snapshot) {
        // render() has already validated both serialized models on temporary
        // native objects. Publication is at a quiescent Fcitx-thread boundary.
        std::istringstream history(snapshot.history), dictionary(snapshot.dictionary);
        ime_.model()->load(history);
        ime_.dict()->load(libime::PinyinDictionary::UserDict, dictionary, libime::PinyinDictFormat::Binary);
    }
    void ensureReady() const {
        if (paused_ || generation_->fenced())
            throw std::logic_error("native learning engine requires recovery/seal");
    }
    libime::PinyinIME &ime_;
    std::unique_ptr<NativeLearningGeneration> generation_;
    Publisher publish_;
    std::function<bool()> quiescent_;
    bool paused_ = false;
};
} // namespace fcitx::android::correction
#endif
