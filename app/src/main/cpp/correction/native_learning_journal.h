// SPDX-License-Identifier: LGPL-2.1-or-later
#ifndef FCITX5_ANDROID_NATIVE_LEARNING_JOURNAL_H
#define FCITX5_ANDROID_NATIVE_LEARNING_JOURNAL_H

#include <libime/core/historybigram.h>
#include <libime/core/userlanguagemodel.h>
#include <libime/pinyin/pinyindictionary.h>
#include <fcitx-utils/utf8.h>
#include <algorithm>
#include <cmath>
#include <array>
#include <cstring>
#include <string_view>
#include <cstdint>
#include <functional>
#include <sstream>
#include <stdexcept>
#include <string>
#include <vector>

namespace fcitx::android::correction {

class NativeCommitUnknown : public std::runtime_error {
public:
    NativeCommitUnknown() : std::runtime_error("C2 publication outcome requires reopen/reconciliation") {}
};

class NativeJournalCapacity : public std::invalid_argument {
public:
    NativeJournalCapacity() : std::invalid_argument("native learning journal requires compaction") {}
};

// The two blobs form ONE generation. Callers must not publish them separately.
struct NativeLearningSnapshot {
    std::string history;
    std::string dictionary;
};
struct NativeDictionaryAddition {
    std::string fullPinyin;
    std::string word;
    float cost;
};
// Captured at learnWord's validated selection boundary, never inferred from
// commit text. additions includes eligible pairs even when already present:
// later valid selection must recreate a pair if its earlier creator is removed.
struct NativeLearningIntent {
    std::uint64_t receipt;
    std::vector<std::string> historyWords;
    std::vector<NativeDictionaryAddition> additions;
    // Native custom words skip history on first insertion; subsequent valid
    // selections learn history. Re-evaluate this branch against replay state.
    bool historyOnlyIfDictionaryExisted = false;
    // Selected user-only pairs are dependencies even when native learn()
    // would only add history. Preserve them if an earlier creator is withdrawn.
    std::vector<NativeDictionaryAddition> references{};
    // Native source policy, not a caller-side candidate text heuristic.
    // Such learning still participates in replay but cannot be auto-withdrawn.
    bool retractable = true;
};

// Fcitx-thread-only reconstruction. This class never changes the live engine,
// reads private files, chooses candidates or writes a persistence generation.
// Engine hooks and an atomic generation store must be connected before use.
class NativeLearningJournal {
public:
    explicit NativeLearningJournal(NativeLearningSnapshot baseline)
        : baseline_(std::move(baseline)) {
        if (baseline_.history.size() > maxBlobBytes ||
            baseline_.dictionary.size() > maxBlobBytes) {
            throw std::invalid_argument("native baseline exceeds limit");
        }
        // Reject corrupt baselines before retaining any learning effects.
        render();
    }

    // Pure semantic validation, independent of capacity or disk publication.
    static std::size_t validateIntent(const NativeLearningIntent &effect) {
        if (!effect.receipt || effect.historyWords.size() > 128 ||
            effect.additions.size() > 128 || effect.references.size() > 128)
            throw std::invalid_argument("invalid native learning receipt");
        if (effect.historyOnlyIfDictionaryExisted && effect.additions.size() != 1)
            throw std::invalid_argument("invalid conditional learning intent");
        std::size_t bytes = 0;
        for (const auto &word : effect.historyWords) {
            validateWord(word);
            bytes += word.size();
        }
        auto validatePairs = [&](const auto &pairs) { for (const auto &addition : pairs) {
            validateWord(addition.word);
            const auto &py = addition.fullPinyin;
            if (py.empty() || py.size() > 512 || py.front() == '\'' ||
                py.back() == '\'' || py.find("''") != std::string::npos ||
                !std::all_of(py.begin(), py.end(), [](unsigned char c) {
                    return (c >= 'a' && c <= 'z') || c == '\'';
                }) || !std::isfinite(addition.cost)) {
                throw std::invalid_argument("invalid native dictionary effect");
            }
            // Encoding validates syllables without loading or serializing the
            // baseline. Do not rebuild a user's dictionaries on every commit.
            libime::PinyinEncoder::encodeFullPinyinWithFlags(
                py, libime::PinyinFuzzyFlag::VE_UE);
            bytes += py.size() + addition.word.size();
        } };
        validatePairs(effect.additions);
        validatePairs(effect.references);
        // Include every length/count/flag/cost byte. With both 64 MiB
        // baseline blobs this still guarantees exportState fits its 136 MiB
        // bound; never accept a receipt that can only fail during later save.
        const auto encodedBytes = bytes + 23 + 4 * effect.historyWords.size() +
            12 * (effect.additions.size() + effect.references.size());
        if (bytes > 8192) throw std::invalid_argument("native intent exceeds limit");
        return encodedBytes;
    }

    void append(NativeLearningIntent effect) {
        if (publishing_) throw std::logic_error("native generation publication in progress");
        const auto encodedBytes = validateIntent(effect);
        if (std::any_of(entries_.begin(), entries_.end(), [&](const Entry &entry) {
                return entry.effect.receipt == effect.receipt;
            })) throw std::invalid_argument("duplicate native learning receipt");
        if (entries_.size() >= maxEntries ||
            retainedBytes_ + encodedBytes > 4 * 1024 * 1024) throw NativeJournalCapacity();
        entries_.push_back({std::move(effect), true});
        retainedBytes_ += encodedBytes;
    }

    bool retract(std::uint64_t receipt,
                 const std::function<void(const NativeLearningSnapshot &)> &publish =
                     [](const NativeLearningSnapshot &) {}) {
        return retractMany({receipt}, publish);
    }

    bool retractMany(const std::vector<std::uint64_t> &receipts,
                     const std::function<void(const NativeLearningSnapshot &)> &publish =
                         [](const NativeLearningSnapshot &) {}) {
        if (publishing_) throw std::logic_error("native generation publication in progress");
        if (receipts.empty() || receipts.size() > 256)
            throw std::invalid_argument("invalid native withdrawal batch");
        std::vector<Entry *> selected;
        std::vector<std::uint64_t> seen;
        for (auto receipt : receipts) {
            if (!receipt || std::find(seen.begin(), seen.end(), receipt) != seen.end())
                throw std::invalid_argument("invalid native withdrawal receipt");
            seen.push_back(receipt);
            const auto entry = std::find_if(entries_.begin(), entries_.end(), [&](const Entry &e) {
                return e.effect.receipt == receipt;
            });
            if (entry == entries_.end() || !entry->effect.retractable) return false;
            if (entry->active) selected.push_back(&*entry);
        }
        if (selected.empty()) return false;
        for (auto *entry : selected) entry->active = false;
        publishing_ = true;
        try { publish(render()); }
        catch (...) {
            for (auto *entry : selected) entry->active = true;
            publishing_ = false;
            throw;
        }
        publishing_ = false;
        return true;
    }

    NativeLearningSnapshot render() const {
        libime::UserLanguageModel model;
        libime::PinyinDictionary dictionary;
        std::istringstream history(baseline_.history);
        std::istringstream words(baseline_.dictionary);
        model.load(history);
        dictionary.load(libime::PinyinDictionary::UserDict, words,
                        libime::PinyinDictFormat::Binary);
        for (const auto &entry : entries_) {
            if (!entry.active) continue;
            for (const auto &reference : entry.effect.references) {
                if (!dictionary.lookupWord(libime::PinyinDictionary::UserDict,
                                           reference.fullPinyin, reference.word))
                    dictionary.addWord(libime::PinyinDictionary::UserDict,
                                       reference.fullPinyin, reference.word, reference.cost);
            }
            bool added = false;
            for (const auto &addition : entry.effect.additions) {
                // learnWord only adds absent pairs. A later duplicate must not
                // overwrite the original cost. In libime 1.1.12 lookupWord's
                // optional value is raw trie bits converted to float: use it
                // for presence only, never for a cost comparison.
                const auto previous = dictionary.lookupWord(
                    libime::PinyinDictionary::UserDict,
                    addition.fullPinyin, addition.word);
                if (!previous) {
                    added = true;
                    dictionary.addWord(
                    libime::PinyinDictionary::UserDict,
                    addition.fullPinyin, addition.word, addition.cost);
                }
            }
            if (!entry.effect.historyWords.empty() &&
                !(entry.effect.historyOnlyIfDictionaryExisted && added))
                model.history().add(entry.effect.historyWords);
        }
        std::ostringstream nextHistory, nextWords;
        model.save(nextHistory);
        dictionary.save(libime::PinyinDictionary::UserDict, nextWords,
                        libime::PinyinDictFormat::Binary);
        NativeLearningSnapshot next{nextHistory.str(), nextWords.str()};
        if (next.history.size() > maxBlobBytes || next.dictionary.size() > maxBlobBytes)
            throw std::invalid_argument("native reconstruction exceeds limit");
        return next;
    }


    // Fold only an old chronological prefix into trusted state. Keep recent
    // receipts in order; dropping arbitrary middle entries changes history's
    // recency pools and is not an equivalent compaction.
    NativeLearningJournal compacted(std::size_t retain = 256) const {
        if (publishing_) throw std::logic_error("cannot compact during publication");
        if (retain > 256) throw std::invalid_argument("native receipt retention exceeds limit");
        if (entries_.size() <= retain) return *this;
        const auto split = entries_.size() - retain;
        NativeLearningJournal prefix(baseline_);
        for (std::size_t i = 0; i < split; ++i) {
            prefix.append(entries_[i].effect);
            prefix.entries_.back().active = entries_[i].active;
        }
        NativeLearningJournal next(prefix.render());
        for (std::size_t i = split; i < entries_.size(); ++i) {
            next.append(entries_[i].effect);
            next.entries_.back().active = entries_[i].active;
        }
        return next;
    }

    // One bounded portable payload for an atomic generation store. Never write
    // history and dictionary as independently authoritative C2 generations.
    // CRC32 detects accidental corruption; it is NOT authentication/encryption.
    std::string exportState() const {
        StateWriter writer;
        writer.number(0x43324a31, 4); // C2J1
        writer.number(2, 4);
        writer.blob(baseline_.history);
        writer.blob(baseline_.dictionary);
        writer.number(entries_.size(), 4);
        for (const auto &entry : entries_) {
            const auto &effect = entry.effect;
            writer.number(effect.receipt, 8);
            writer.number(entry.active, 1);
            writer.number(effect.historyOnlyIfDictionaryExisted, 1);
            writer.number(effect.retractable, 1);
            writer.number(effect.historyWords.size(), 4);
            for (const auto &word : effect.historyWords) writer.blob(word);
            auto pairs = [&](const auto &values) {
                writer.number(values.size(), 4);
                for (const auto &value : values) {
                    writer.blob(value.fullPinyin);
                    writer.blob(value.word);
                    static_assert(sizeof(float) == sizeof(std::uint32_t));
                    std::uint32_t bits;
                    std::memcpy(&bits, &value.cost, sizeof(bits));
                    writer.number(bits, 4);
                }
            };
            pairs(effect.additions);
            pairs(effect.references);
        }
        writer.number(checksum(writer.data), 4);
        return std::move(writer.data);
    }

    static NativeLearningJournal fromState(std::string_view bytes) {
        if (bytes.size() < 24 || bytes.size() > maxStateBytes)
            throw std::invalid_argument("invalid native journal size");
        StateReader footer{bytes.substr(bytes.size() - 4)};
        if (footer.number(4) != checksum(bytes.substr(0, bytes.size() - 4)))
            throw std::invalid_argument("native journal checksum mismatch");
        StateReader reader{bytes.substr(0, bytes.size() - 4)};
        if (reader.number(4) != 0x43324a31 || reader.number(4) != 2)
            throw std::invalid_argument("unsupported native journal version");
        NativeLearningSnapshot baseline;
        baseline.history = reader.blob(maxBlobBytes);
        baseline.dictionary = reader.blob(maxBlobBytes);
        NativeLearningJournal journal(std::move(baseline));
        const auto count = reader.count(maxEntries);
        for (std::size_t i = 0; i < count; ++i) {
            NativeLearningIntent effect;
            effect.receipt = reader.number(8);
            const bool active = reader.boolean();
            effect.historyOnlyIfDictionaryExisted = reader.boolean();
            effect.retractable = reader.boolean();
            auto words = reader.count(128);
            for (std::size_t j = 0; j < words; ++j)
                effect.historyWords.push_back(reader.blob(512));
            auto pairs = [&](auto &values) {
                auto size = reader.count(128);
                for (std::size_t j = 0; j < size; ++j) {
                    NativeDictionaryAddition value;
                    value.fullPinyin = reader.blob(512);
                    value.word = reader.blob(512);
                    const auto bits = static_cast<std::uint32_t>(reader.number(4));
                    std::memcpy(&value.cost, &bits, sizeof(bits));
                    values.push_back(std::move(value));
                }
            };
            pairs(effect.additions);
            pairs(effect.references);
            journal.append(std::move(effect)); // Same semantic validation as live appends.
            journal.entries_.back().active = active;
        }
        if (reader.offset != reader.data.size())
            throw std::invalid_argument("trailing native journal bytes");
        return journal;
    }

    std::uint64_t maxReceipt() const {
        std::uint64_t result = 0;
        for (const auto &entry : entries_) result = std::max(result, entry.effect.receipt);
        return result;
    }

    static constexpr std::size_t maxStateBytes = 136 * 1024 * 1024;

private:
    friend class NativeLearningGeneration;
    static std::uint32_t checksum(std::string_view bytes) {
        static const auto table = [] {
            std::array<std::uint32_t, 256> result{};
            for (std::uint32_t i = 0; i < 256; ++i) {
                auto crc = i;
                for (unsigned bit = 0; bit < 8; ++bit)
                    crc = (crc >> 1) ^ ((crc & 1) ? 0xedb88320U : 0);
                result[i] = crc;
            }
            return result;
        }();
        std::uint32_t crc = 0xffffffffU;
        for (unsigned char c : bytes) crc = (crc >> 8) ^ table[(crc ^ c) & 255];
        return crc ^ 0xffffffffU;
    }
    struct StateWriter {
        std::string data;
        void number(std::uint64_t value, unsigned width) {
            if (data.size() > maxStateBytes - width)
                throw std::invalid_argument("native journal serialization exceeds limit");
            for (unsigned i = width; i > 0; --i)
                data.push_back(static_cast<char>((value >> ((i - 1) * 8)) & 255));
        }
        void blob(std::string_view value) {
            if (value.size() > maxBlobBytes || data.size() > maxStateBytes - value.size() - 4)
                throw std::invalid_argument("native journal serialization exceeds limit");
            number(value.size(), 4);
            data.append(value);
        }
    };
    struct StateReader {
        std::string_view data;
        std::size_t offset = 0;
        std::uint64_t number(unsigned width) {
            if (width > data.size() - offset)
                throw std::invalid_argument("truncated native journal");
            std::uint64_t value = 0;
            for (unsigned i = 0; i < width; ++i)
                value = (value << 8) | static_cast<unsigned char>(data[offset++]);
            return value;
        }
        std::size_t count(std::size_t limit) {
            const auto value = number(4);
            if (value > limit) throw std::invalid_argument("native journal count exceeds limit");
            return value;
        }
        std::string blob(std::size_t limit) {
            const auto length = count(limit);
            if (length > data.size() - offset)
                throw std::invalid_argument("truncated native journal blob");
            std::string result(data.substr(offset, length)); offset += length; return result;
        }
        bool boolean() {
            const auto value = number(1);
            if (value > 1) throw std::invalid_argument("noncanonical native journal flag");
            return value != 0;
        }
    };
    static constexpr std::size_t maxBlobBytes = 64 * 1024 * 1024;
    static constexpr std::size_t maxEntries = 4096;
    struct Entry { NativeLearningIntent effect; bool active; };
    static void validateWord(const std::string &word) {
        if (word.empty() || word.size() > 512 || !fcitx::utf8::validate(word) ||
            std::any_of(word.begin(), word.end(), [](unsigned char c) { return c < 32; }))
            throw std::invalid_argument("invalid native learning word");
    }
    NativeLearningSnapshot baseline_;
    std::vector<Entry> entries_;
    std::size_t retainedBytes_ = 0;
    bool publishing_ = false;
};
} // namespace fcitx::android::correction
#endif
