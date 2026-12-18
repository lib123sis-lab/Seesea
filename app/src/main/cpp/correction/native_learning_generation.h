// SPDX-License-Identifier: LGPL-2.1-or-later
#ifndef FCITX5_ANDROID_NATIVE_LEARNING_GENERATION_H
#define FCITX5_ANDROID_NATIVE_LEARNING_GENERATION_H
#include "native_learning_journal.h"
#include <limits>

namespace fcitx::android::correction {
// Durable identity plus a reserved sequence high-water mark. The engine owner
// must supply a fresh OS-random epoch on initial adoption or a sealed boundary.
// Saving a reservation BEFORE issuing any ID prevents reuse after a crash
// even if Java evidence reached disk but the native event itself did not.
class NativeLearningGeneration {
public:
    using Epoch = std::array<unsigned char, 16>;
    using Publisher = std::function<void(const NativeLearningGeneration &)>;
    NativeLearningGeneration(NativeLearningSnapshot baseline, Epoch epoch)
        : journal_(std::move(baseline)), epoch_(epoch) { validateEpoch(epoch_); }

    NativeLearningGeneration(const NativeLearningGeneration &) = delete;
    NativeLearningGeneration &operator=(const NativeLearningGeneration &) = delete;
    NativeLearningGeneration(NativeLearningGeneration &&other)
        : journal_(takeJournal(other)), epoch_(other.epoch_),
          reserved_(other.reserved_), issued_(other.issued_) {}
    NativeLearningGeneration &operator=(NativeLearningGeneration &&) = delete;

    std::uint64_t record(NativeLearningIntent intent, const Publisher &publishReservation) {
        ensureReady();
        if (issued_ == std::numeric_limits<std::uint64_t>::max())
            throw std::overflow_error("C2 receipt sequence exhausted; seal required");
        intent.receipt = issued_ + 1;
        NativeLearningJournal::validateIntent(intent); // Before reservation OR compaction can publish.
        Guard guard(publishing_);
        if (issued_ == reserved_) {
            if (reserved_ == std::numeric_limits<std::uint64_t>::max())
                throw std::overflow_error("C2 receipt sequence exhausted; seal required");
            const auto previous = reserved_;
            reserved_ += std::min<std::uint64_t>(128,
                std::numeric_limits<std::uint64_t>::max() - reserved_);
            try { publishReservation(*this); }
            catch (const NativeCommitUnknown &) { fenced_ = true; throw; }
            catch (...) { reserved_ = previous; throw; }
        }
        try { journal_.append(intent); }
        catch (const NativeJournalCapacity &) {
            compactJournal(publishReservation, 256);
            journal_.append(std::move(intent));
        }
        return ++issued_;
    }

    void compact(const Publisher &publish, std::size_t retain = 256) {
        ensureReady();
        Guard guard(publishing_);
        compactJournal(publish, retain);
    }

    bool retract(const Epoch &epoch, const std::vector<std::uint64_t> &receipts,
                 const Publisher &publish) {
        ensureReady();
        if (epoch != epoch_) return false;
        Guard guard(publishing_);
        try {
            return journal_.retractMany(receipts, [&](const NativeLearningSnapshot &) { publish(*this); });
        } catch (const NativeCommitUnknown &) {
            // journal restores its in-memory active flags on callback exception.
            // Neither those flags nor the live engine are now authoritative:
            // prohibit every further operation until owner closes/reloads.
            fenced_ = true; throw;
        }
    }

    NativeLearningSnapshot render() const { ensureReady(); return journal_.render(); }
    const Epoch &epoch() const { return epoch_; }
    bool fenced() const { return fenced_; }

    std::string exportState() const {
        if (fenced_) throw std::logic_error("C2 owner requires reconciliation");
        NativeLearningJournal::StateWriter writer;
        writer.number(0x43324731, 4); // C2G1
        writer.number(1, 4);
        for (auto byte : epoch_) writer.number(byte, 1);
        writer.number(reserved_, 8);
        const auto payload = journal_.exportState();
        if (payload.size() > NativeLearningJournal::maxStateBytes - 40)
            throw std::invalid_argument("C2 generation encoding exceeds limit");
        writer.number(payload.size(), 4);
        writer.data.append(payload);
        writer.number(NativeLearningJournal::checksum(writer.data), 4);
        return std::move(writer.data);
    }

    static NativeLearningGeneration fromState(std::string_view bytes) {
        if (bytes.size() < 64 || bytes.size() > NativeLearningJournal::maxStateBytes)
            throw std::invalid_argument("invalid C2 generation length");
        NativeLearningJournal::StateReader footer{bytes.substr(bytes.size() - 4)};
        if (footer.number(4) != NativeLearningJournal::checksum(bytes.substr(0, bytes.size() - 4)))
            throw std::invalid_argument("C2 generation checksum mismatch");
        NativeLearningJournal::StateReader reader{bytes.substr(0, bytes.size() - 4)};
        if (reader.number(4) != 0x43324731 || reader.number(4) != 1)
            throw std::invalid_argument("unsupported C2 generation format");
        Epoch epoch;
        for (auto &byte : epoch) byte = static_cast<unsigned char>(reader.number(1));
        validateEpoch(epoch);
        const auto reserved = reader.number(8);
        auto journal = NativeLearningJournal::fromState(reader.blob(NativeLearningJournal::maxStateBytes));
        if (reader.offset != reader.data.size() || journal.maxReceipt() > reserved)
            throw std::invalid_argument("invalid C2 generation reservation");
        return NativeLearningGeneration(std::move(journal), epoch, reserved);
    }

private:
    NativeLearningGeneration(NativeLearningJournal journal, Epoch epoch, std::uint64_t reserved)
        : journal_(std::move(journal)), epoch_(epoch), reserved_(reserved), issued_(reserved) {}
    struct Guard {
        bool &flag;
        explicit Guard(bool &value) : flag(value) { flag = true; }
        ~Guard() { flag = false; }
    };
    void compactJournal(const Publisher &publish, std::size_t retain) {
        auto replacement = journal_.compacted(retain);
        auto previous = std::move(journal_);
        journal_ = std::move(replacement);
        try { publish(*this); }
        catch (const NativeCommitUnknown &) { fenced_ = true; throw; }
        catch (...) { journal_ = std::move(previous); throw; }
    }
    static NativeLearningJournal takeJournal(NativeLearningGeneration &other) {
        other.ensureReady(); // Reject transfer while publishing or already fenced.
        auto journal = std::move(other.journal_);
        other.fenced_ = true; // Moved-from counters must never issue duplicate IDs.
        return journal;
    }
    static void validateEpoch(const Epoch &epoch) {
        if (std::all_of(epoch.begin(), epoch.end(), [](auto value) { return !value; }))
            throw std::invalid_argument("zero C2 generation identity");
    }
    void ensureReady() const {
        if (fenced_) throw std::logic_error("C2 owner requires reconciliation");
        if (publishing_) throw std::logic_error("C2 owner publication already in progress");
    }
    NativeLearningJournal journal_;
    Epoch epoch_;
    std::uint64_t reserved_ = 0;
    std::uint64_t issued_ = 0; // Never restored as a reusable cursor: restart begins at reserved_.
    bool publishing_ = false;
    bool fenced_ = false;
};
} // namespace fcitx::android::correction
#endif
