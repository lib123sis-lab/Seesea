// SPDX-License-Identifier: LGPL-2.1-or-later
#ifndef FCITX5_ANDROID_NATIVE_PINNED_STORE_H
#define FCITX5_ANDROID_NATIVE_PINNED_STORE_H

// Authoritative store for user-pinned correction rules on the native side.
//
// The Java record (CorrectionLearning) also carries a pinned flag, but the pin
// set lives here so that the persistence layer, not the UI layer, owns it. The
// file is a small, sorted, newline-delimited list published atomically, so a
// crash either leaves the previous generation or the new one and never a mix.
//
// Deliberately free of fcitx/libime includes: it is exercised by a standalone
// host test and must never pull the engine into the unit-test binary.

#include <algorithm>
#include <cerrno>
#include <cstdint>
#include <cstring>
#include <fcntl.h>
#include <string>
#include <string_view>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

namespace fcitx::android::correction {

class NativePinnedStore {
public:
    static constexpr const char *fileName = "pinned-c2.txt";
    static constexpr const char *pendingName = "pinned-c2.pending";
    static constexpr std::size_t maxKeyBytes = 512;
    static constexpr std::size_t maxKeys = 512;
    static constexpr std::string_view header = "C2PIN1";

    explicit NativePinnedStore(std::string directory) : directory_(std::move(directory)) {}

    // Loads the published generation. A missing file is an empty set; a corrupt
    // one is reported instead of silently dropping the user's pins.
    bool load(std::string &error) {
        keys_.clear();
        const auto path = directory_ + "/" + fileName;
        const int fd = open(path.c_str(), O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
        if (fd < 0) {
            if (errno == ENOENT) return true;
            error = "open pinned store: " + std::string(std::strerror(errno));
            return false;
        }
        struct stat metadata {};
        if (fstat(fd, &metadata) < 0) {
            close(fd);
            error = "stat pinned store";
            return false;
        }
        if (metadata.st_size <= 0 || metadata.st_size > 512 * 1024) {
            close(fd);
            error = "invalid pinned store length";
            return false;
        }
        std::string bytes(static_cast<std::size_t>(metadata.st_size), '\0');
        std::size_t offset = 0;
        while (offset < bytes.size()) {
            const auto size = read(fd, bytes.data() + offset, bytes.size() - offset);
            if (size < 0 && errno == EINTR) continue;
            if (size <= 0) {
                close(fd);
                error = "short read on pinned store";
                return false;
            }
            offset += static_cast<std::size_t>(size);
        }
        close(fd);
        return parse(bytes, error);
    }

    bool contains(std::string_view key) const {
        return std::binary_search(keys_.begin(), keys_.end(), key);
    }

    const std::vector<std::string> &keys() const { return keys_; }

    // Both mutations are idempotent and only touch the published file on change.
    bool pin(const std::string &key, std::string &error) {
        if (!validKey(key)) {
            error = "invalid pin key";
            return false;
        }
        if (contains(key)) return true;
        if (keys_.size() >= maxKeys) {
            error = "pin limit reached";
            return false;
        }
        keys_.push_back(key);
        std::sort(keys_.begin(), keys_.end());
        return publish(error);
    }

    bool unpin(const std::string &key, std::string &error) {
        if (!validKey(key)) {
            error = "invalid pin key";
            return false;
        }
        const auto at = std::lower_bound(keys_.begin(), keys_.end(), key);
        if (at == keys_.end() || *at != key) return true;
        keys_.erase(at);
        return publish(error);
    }

    std::string serialize() const {
        std::string out(header);
        out += '\n';
        for (const auto &key : keys_) {
            out += key;
            out += '\n';
        }
        out += checksum();
        out += '\n';
        return out;
    }

    bool parse(std::string_view bytes, std::string &error) {
        std::vector<std::string> parsed;
        std::size_t offset = 0;
        auto next = [&](std::string &line) {
            if (offset >= bytes.size()) return false;
            const auto end = bytes.find('\n', offset);
            if (end == std::string_view::npos) return false;
            line.assign(bytes.substr(offset, end - offset));
            offset = end + 1;
            return true;
        };
        std::string line;
        if (!next(line) || line != header) {
            error = "unsupported pinned store header";
            return false;
        }
        // Layout: header line, one key per line, then the checksum line.
        std::string_view rest = bytes.substr(offset);
        if (rest.empty() || rest.back() != char(10)) {
            error = "truncated pinned store";
            return false;
        }
        rest.remove_suffix(1);
        const auto split = rest.rfind(char(10));
        if (split == std::string_view::npos) {
            error = "truncated pinned store";
            return false;
        }
        const auto body = rest.substr(0, split);
        const auto expect = rest.substr(split + 1);
        if (std::string(expect) != checksumOf(body)) {
            error = "pinned store checksum mismatch";
            return false;
        }
        offset = 0;
        while (offset < body.size()) {
            const auto end = body.find(char(10), offset);
            std::string key(body.substr(offset, end == std::string_view::npos ? body.size() - offset
                                                                             : end - offset));
            offset = end == std::string_view::npos ? body.size() : end + 1;
            if (key.empty()) continue;
            if (!validKey(key) || parsed.size() >= maxKeys) {
                error = "invalid pinned store entry";
                return false;
            }
            parsed.push_back(std::move(key));
        }
        std::sort(parsed.begin(), parsed.end());
        if (std::adjacent_find(parsed.begin(), parsed.end()) != parsed.end()) {
            error = "duplicate pinned store entry";
            return false;
        }
        keys_ = std::move(parsed);
        return true;
    }

    static bool validKey(std::string_view key) {
        if (key.empty() || key.size() > maxKeyBytes) return false;
        if (key.find('\n') != std::string_view::npos) return false;
        // type|query|wrong|right|sha256
        std::size_t fields = 1;
        for (char c : key) {
            if (c == '|') ++fields;
        }
        return fields == 5;
    }

private:
    bool publish(std::string &error) {
        const auto pending = directory_ + "/" + pendingName;
        const auto published = directory_ + "/" + fileName;
        const auto bytes = serialize();
        unlink(pending.c_str());
        const int fd = open(pending.c_str(), O_CREAT | O_EXCL | O_WRONLY | O_CLOEXEC | O_NOFOLLOW, 0600);
        if (fd < 0) {
            error = "create pinned staging file";
            return false;
        }
        std::size_t offset = 0;
        bool ok = true;
        while (offset < bytes.size()) {
            const auto size = write(fd, bytes.data() + offset, bytes.size() - offset);
            if (size < 0 && errno == EINTR) continue;
            if (size <= 0) { ok = false; break; }
            offset += static_cast<std::size_t>(size);
        }
        if (ok && fsync(fd) < 0) ok = false;
        close(fd);
        if (!ok) {
            unlink(pending.c_str());
            error = "write pinned store";
            return false;
        }
        if (rename(pending.c_str(), published.c_str()) < 0) {
            unlink(pending.c_str());
            error = "publish pinned store";
            return false;
        }
        const int dir = open(directory_.c_str(), O_RDONLY | O_DIRECTORY | O_CLOEXEC);
        if (dir >= 0) {
            fsync(dir);
            close(dir);
        }
        return true;
    }

    static std::uint64_t fnv(std::string_view bytes) {
        std::uint64_t hash = 1469598103934665603ULL;
        for (unsigned char c : bytes) {
            hash ^= c;
            hash *= 1099511628211ULL;
        }
        return hash;
    }

    static std::string checksumOf(std::string_view body) {
        char buffer[17];
        std::snprintf(buffer, sizeof(buffer), "%016llx",
                      static_cast<unsigned long long>(fnv(body)));
        return std::string(buffer);
    }

    std::string checksum() const {
        std::string body;
        for (std::size_t i = 0; i < keys_.size(); ++i) {
            if (i) body += '\n'; 
            body += keys_[i];
        }
        return checksumOf(body);
    }

    std::string directory_;
    std::vector<std::string> keys_;
};

} // namespace fcitx::android::correction

#endif
