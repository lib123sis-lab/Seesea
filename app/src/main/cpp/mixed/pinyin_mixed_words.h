// SPDX-License-Identifier: LGPL-2.1-or-later
#pragma once
#include <algorithm>
#include <cstdint>
#include <istream>
#include <iterator>
#include <stdexcept>
#include <string>
#include <string_view>
#include <vector>

namespace fcitx::android::mixed {
// Reuse the bundled spell vocabulary. Nothing here reads personal input files.
class PinyinMixedWords {
public:
    struct Match { std::string word; size_t inputLength; uint16_t frequency; };
    void load(std::istream &input) {
        std::string bytes{std::istreambuf_iterator<char>(input), {}};
        if (bytes.size() < 12 || bytes.compare(0, 8, "FSCD0000"))
            throw std::invalid_argument("Invalid spell dictionary header");
        auto byte = [&](size_t i) { return static_cast<unsigned char>(bytes[i]); };
        uint32_t count = byte(8) | (uint32_t(byte(9)) << 8) |
                         (uint32_t(byte(10)) << 16) | (uint32_t(byte(11)) << 24);
        std::vector<Entry> entries;
        size_t pos = 12;
        for (uint32_t n = 0; n < count; ++n) {
            if (pos + 2 > bytes.size()) throw std::invalid_argument("Truncated spell dictionary");
            uint16_t frequency = byte(pos) | (uint16_t(byte(pos + 1)) << 8);
            pos += 2;
            auto end = bytes.find('\0', pos);
            if (end == std::string::npos) throw std::invalid_argument("Truncated spell word");
            auto word = std::string_view(bytes).substr(pos, end - pos);
            uint64_t key = encode(word);
            if (key && word.size() >= 3)
                entries.push_back({key, static_cast<uint32_t>(pos), frequency,
                                   static_cast<uint8_t>(word.size())});
            pos = end + 1;
        }
        if (pos != bytes.size()) throw std::invalid_argument("Spell dictionary count mismatch");
        std::sort(entries.begin(), entries.end(), [](auto &a, auto &b) {
            if (a.key != b.key) return a.key < b.key;
            if (a.frequency != b.frequency) return a.frequency > b.frequency;
            return a.offset < b.offset;
        });
        bytes_ = std::move(bytes); entries_ = std::move(entries);
    }
    size_t size() const { return entries_.size(); }
    std::vector<Match> prefixes(std::string_view query, bool nine, size_t limit) const {
        std::vector<Match> result;
        if (!limit || query.size() < 3) return result;
        auto length = std::min<size_t>(18, query.size());
        for (; length >= 3 && result.size() < limit; --length) {
            auto prefix = query.substr(0, length);
            uint64_t key = 0;
            if (nine) {
                for (char c : prefix) {
                    if (c < '2' || c > '9') { key = 0; break; }
                    key = key * 10 + c - '0';
                }
            } else key = encode(prefix);
            if (!key) continue;
            auto it = std::lower_bound(entries_.begin(), entries_.end(), key,
                                      [](auto &entry, uint64_t k) { return entry.key < k; });
            for (; it != entries_.end() && it->key == key && result.size() < limit; ++it) {
                auto word = std::string_view(bytes_).substr(it->offset, it->length);
                if (!nine && !std::equal(prefix.begin(), prefix.end(), word.begin(),
                    [](char a, char b) { return lower(a) == lower(b); })) continue;
                std::string value(nine ? word : prefix);
                if (std::none_of(result.begin(), result.end(), [&](auto &r) { return r.word == value; }))
                    result.push_back({std::move(value), length, it->frequency});
            }
        }
        return result;
    }
private:
    struct Entry { uint64_t key; uint32_t offset; uint16_t frequency; uint8_t length; };
    static char lower(char c) { return c >= 'A' && c <= 'Z' ? c + ('a' - 'A') : c; }
    static uint64_t encode(std::string_view word) {
        if (word.empty() || word.size() > 18) return 0;
        constexpr char digits[] = "22233344455566677778889999";
        uint64_t key = 0;
        for (char c : word) {
            c = lower(c);
            if (c < 'a' || c > 'z') return 0;
            key = key * 10 + digits[c - 'a'] - '0';
        }
        return key;
    }
    std::string bytes_;
    std::vector<Entry> entries_;
};
}
