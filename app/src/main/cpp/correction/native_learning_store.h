// SPDX-License-Identifier: LGPL-2.1-or-later
#ifndef FCITX5_ANDROID_NATIVE_LEARNING_STORE_H
#define FCITX5_ANDROID_NATIVE_LEARNING_STORE_H
#include "native_learning_journal.h"
#include <cerrno>
#include <fcntl.h>
#include <optional>
#include <sys/file.h>
#include <sys/stat.h>
#include <system_error>
#include <unistd.h>

namespace fcitx::android::correction {
enum class NativeCommitStage { BeforeWrite, AfterWrite, AfterFileSync, AfterRename, AfterDirectorySync };

// One authoritative file contains baseline history+dictionary AND all receipts.
// Call only on the Fcitx thread at explicit save/withdrawal boundaries; this does
// not schedule per-keystroke serialization. Directory must already be private.
// Other restore/import writers must share the lease before runtime integration.
class AtomicNativeJournalStore {
    class File {
    public:
        explicit File(int value = -1) : value_(value) {}
        ~File() { if (value_ >= 0) close(value_); }
        File(const File &) = delete;
        File &operator=(const File &) = delete;
        int get() const { return value_; }
    private:
        int value_;
    };
public:
    using FaultHook = std::function<void(NativeCommitStage)>;
    explicit AtomicNativeJournalStore(const std::string &directory, FaultHook hook = {})
        : directory_(open(directory.c_str(), O_RDONLY | O_DIRECTORY | O_CLOEXEC | O_NOFOLLOW)),
          hook_(std::move(hook)) {
        if (directory_.get() < 0) ioError("open C2 directory");
        validate(directory_.get(), true);
        lock_.emplace(openat(directory_.get(), lockName,
                            O_CREAT | O_RDWR | O_CLOEXEC | O_NOFOLLOW, 0600));
        if (lock_->get() < 0) ioError("open C2 writer lease");
        validate(lock_->get(), false);
        if (flock(lock_->get(), LOCK_EX | LOCK_NB) < 0) ioError("acquire C2 writer lease");
    }
    AtomicNativeJournalStore(const AtomicNativeJournalStore &) = delete;
    AtomicNativeJournalStore &operator=(const AtomicNativeJournalStore &) = delete;

    std::optional<NativeLearningJournal> load() { return loadAs<NativeLearningJournal>(); }

    template<class State>
    std::optional<State> loadAs() {
        ensureWritable();
        File file(openat(directory_.get(), generationName, O_RDONLY | O_CLOEXEC | O_NOFOLLOW));
        if (file.get() < 0) {
            if (errno == ENOENT) return std::nullopt;
            ioError("open C2 generation");
        }
        validate(file.get(), false);
        struct stat metadata{};
        if (fstat(file.get(), &metadata) < 0) ioError("stat C2 generation");
        if (metadata.st_size <= 0 ||
            static_cast<std::uint64_t>(metadata.st_size) > NativeLearningJournal::maxStateBytes)
            throw std::invalid_argument("invalid C2 generation length");
        std::string bytes(static_cast<std::size_t>(metadata.st_size), '\0');
        std::size_t offset = 0;
        while (offset < bytes.size()) {
            const auto size = read(file.get(), bytes.data() + offset, bytes.size() - offset);
            if (size < 0 && errno == EINTR) continue;
            if (size < 0) ioError("read C2 generation");
            if (!size) throw std::invalid_argument("truncated C2 generation file");
            offset += static_cast<std::size_t>(size);
        }
        char extra;
        ssize_t count;
        do { count = read(file.get(), &extra, 1); } while (count < 0 && errno == EINTR);
        if (count < 0) ioError("read C2 generation tail");
        if (count) throw std::invalid_argument("C2 generation changed while reading");
        return State::fromState(bytes);
    }

    template<class State>
    void save(const State &journal) {
        ensureWritable();
        const auto bytes = journal.exportState();
        struct SavingGuard {
            bool &value;
            explicit SavingGuard(bool &flag) : value(flag) { value = true; }
            ~SavingGuard() { value = false; }
        } guard(saving_);
        bool renamed = false;
        try {
            point(NativeCommitStage::BeforeWrite);
            // A crashed prior writer may leave this uncommitted private file.
            // Unlink follows neither symlinks nor hardlinks; never truncates a target.
            if (unlinkat(directory_.get(), pendingName, 0) < 0 && errno != ENOENT)
                ioError("remove stale C2 pending file");
            File pending(openat(directory_.get(), pendingName,
                                O_CREAT | O_EXCL | O_WRONLY | O_CLOEXEC | O_NOFOLLOW, 0600));
            if (pending.get() < 0) ioError("create C2 pending file");
            std::size_t offset = 0;
            while (offset < bytes.size()) {
                const auto size = write(pending.get(), bytes.data() + offset, bytes.size() - offset);
                if (size < 0 && errno == EINTR) continue;
                if (size < 0) ioError("write C2 pending file");
                if (!size) throw std::runtime_error("zero-length C2 generation write");
                offset += static_cast<std::size_t>(size);
            }
            point(NativeCommitStage::AfterWrite);
            sync(pending.get());
            point(NativeCommitStage::AfterFileSync);
            if (renameat(directory_.get(), pendingName, directory_.get(), generationName) < 0)
                ioError("publish C2 generation");
            renamed = true;
            point(NativeCommitStage::AfterRename);
            sync(directory_.get());
            point(NativeCommitStage::AfterDirectorySync);
        } catch (...) {
            // After rename, disk authority may already be the new generation.
            // Do NOT let the caller roll back in memory then retry a stale write.
            // The owner must close/reload and reconcile before using C2 again.
            fenced_ = renamed;
            if (!renamed) unlinkat(directory_.get(), pendingName, 0);
            if (renamed) throw NativeCommitUnknown();
            throw;
        }
    }
    // Durable fence shared with the verified Java stop/restore/start window.
    // It can be written even after an uncertain generation publication: it
    // never changes that authority and forces fresh adoption on the next start.
    void markInvalidated() {
        if (saving_) throw std::logic_error("C2 publication in progress");
        File file(openat(directory_.get(), invalidName,
                         O_CREAT | O_RDWR | O_CLOEXEC | O_NOFOLLOW,0600));
        if(file.get()<0) ioError("open C2 invalidation marker");
        validateMarker(file.get());sync(file.get());sync(directory_.get());
    }
    bool invalidated() {
        File file(openat(directory_.get(),invalidName,O_RDONLY|O_CLOEXEC|O_NOFOLLOW));
        if(file.get()<0){if(errno==ENOENT)return false;ioError("read C2 invalidation marker");}
        validateMarker(file.get());return true;
    }
    void clearInvalidated() {
        ensureWritable();
        if(!invalidated())return;
        if(unlinkat(directory_.get(),invalidName,0)<0)ioError("remove C2 invalidation marker");
        sync(directory_.get());
    }
    bool fenced() const { return fenced_; }

private:
    static constexpr const char *invalidName="c2-native-invalidated";
    static void validateMarker(int fd) {
        validate(fd,false);struct stat info{};
        if(fstat(fd,&info)<0)ioError("stat C2 invalidation marker");
        if(info.st_size!=0)throw std::invalid_argument("invalid C2 marker");
    }
    static constexpr const char *generationName = "c2-native-generation.bin";
    static constexpr const char *pendingName = ".c2-native-generation.pending";
    static constexpr const char *lockName = ".c2-native-generation.lock";
    [[noreturn]] static void ioError(const char *operation) {
        throw std::system_error(errno, std::generic_category(), operation);
    }
    static void validate(int fd, bool directory) {
        struct stat info{};
        if (fstat(fd, &info) < 0) ioError("stat C2 file");
        if ((directory ? !S_ISDIR(info.st_mode) : !S_ISREG(info.st_mode)) ||
            info.st_uid != geteuid() || (info.st_mode & 0077) ||
            (!directory && info.st_nlink != 1))
            throw std::invalid_argument("C2 storage is not a private owned regular resource");
    }
    static void sync(int fd) {
        int result;
        do { result = fsync(fd); } while (result < 0 && errno == EINTR);
        if (result < 0) ioError("sync C2 generation");
    }
    void ensureWritable() const {
        if (fenced_) throw std::logic_error("C2 commit result unknown; reopen required");
        if (saving_) throw std::logic_error("C2 generation publication already in progress");
    }
    void point(NativeCommitStage stage) { if (hook_) hook_(stage); }
    File directory_;
    std::optional<File> lock_;
    FaultHook hook_;
    bool fenced_ = false;
    bool saving_ = false;
};
} // namespace fcitx::android::correction
#endif
