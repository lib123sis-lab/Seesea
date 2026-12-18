// SPDX-License-Identifier: LGPL-2.1-or-later
#ifndef FCITX5_ANDROID_NATIVE_LEARNING_OWNER_H
#define FCITX5_ANDROID_NATIVE_LEARNING_OWNER_H
#include "native_learning_bridge.h"
#include "native_learning_store.h"
namespace fcitx::android::correction {
// Owned by the real pinyin addon, on its Fcitx thread. Private internal storage
// is separate from portable backup payloads. Java must mark invalidation only
// after the engine stops, before any personal restore writes begin.
class NativeLearningOwner {
public:
    NativeLearningOwner(libime::PinyinIME &ime,const std::string &path,std::function<bool()> idle)
        :ime_(ime),store_(path),idle_(std::move(idle)) {
        if(!idle_ || !idle_())throw std::logic_error("C2 owner must start quiescent");
        auto generation=store_.invalidated()?std::optional<NativeLearningGeneration>{}:store_.loadAs<NativeLearningGeneration>();
        if(generation)attach(std::make_unique<NativeLearningGeneration>(std::move(*generation)));
        else adopt();
        endpoint_=std::make_unique<NativeLearningBridgeEndpoint>([this](const auto &epoch,const auto &ids){return withdraw(epoch,ids);});
    }
    NativeLearningOwner(const NativeLearningOwner &)=delete;
    NativeLearningOwner &operator=(const NativeLearningOwner &)=delete;
    NativeLearningReceipt learn(libime::PinyinContext &context,NativeSelectionSource source) {
        ensureUsable();
        if(!engine_) {
            // A trusted mutation is already fenced on disk. Keep ordinary
            // learning while active compositions delay the next safe adoption.
            context.learn();return {};
        }
        try{return engine_->learn(context,source);}
        catch(...){invalidate();throw;}
    }
    int withdraw(const NativeLearningGeneration::Epoch &epoch,const std::vector<std::uint64_t> &ids) {
        ensureUsable();
        if(!idle_())return FCITX_ANDROID_C2_BUSY;
        if(!engine_)adopt();
        try{return engine_->withdraw(epoch,ids)?FCITX_ANDROID_C2_SUCCESS:FCITX_ANDROID_C2_NOT_FOUND;}
        catch(...){invalidate();throw;}
    }
    void save() {
        ensureUsable();
        if(!engine_){if(idle_())adopt();return;}
        try{engine_->save();}catch(...){invalidate();throw;}
    }
    void beginTrustedMutation() {
        ensureUsable();
        // Marker is durable BEFORE allowing an out-of-journal model mutation.
        store_.markInvalidated();engine_.reset();
    }
    void finishTrustedMutation(){if(!engine_ && idle_())adopt();}
private:
    void ensureUsable() const {if(failed_)throw std::logic_error("C2 invalidation failed; restart required");}
    static NativeLearningGeneration::Epoch randomEpoch() {
        int fd=open("/dev/urandom",O_RDONLY|O_CLOEXEC|O_NOFOLLOW);
        if(fd<0)throw std::system_error(errno,std::generic_category(),"open C2 entropy");
        struct Close {int fd;~Close(){close(fd);}} guard{fd};
        NativeLearningGeneration::Epoch epoch{};
        for(std::size_t n=0;n<epoch.size();) {
            auto count=read(fd,epoch.data()+n,epoch.size()-n);
            if(count<0 && errno==EINTR)continue;
            if(count<=0)throw std::runtime_error("C2 OS entropy unavailable");
            n+=static_cast<std::size_t>(count);
        }
        if(std::all_of(epoch.begin(),epoch.end(),[](auto x){return !x;}))
            throw std::runtime_error("C2 OS entropy invalid");
        return epoch;
    }
    void attach(std::unique_ptr<NativeLearningGeneration> generation) {
        engine_=std::make_unique<NativeLearningEngine>(ime_,std::move(generation),
            [this](const auto &state){store_.save(state);},idle_);
    }
    void adopt() {
        if(!idle_())throw std::logic_error("C2 adoption requires idle contexts");
        auto generation=std::make_unique<NativeLearningGeneration>(NativeLearningEngine::capture(ime_),randomEpoch());
        store_.save(*generation); // Establish fresh authority before deleting fence.
        attach(std::move(generation));store_.clearInvalidated();
    }
    void invalidate() {
        // On marker failure prohibit subsequent learning; never expose an
        // untracked legacy mutation beneath a stale authoritative generation.
        try{store_.markInvalidated();}catch(...){failed_=true;throw;}
        engine_.reset();
    }
    libime::PinyinIME &ime_;
    AtomicNativeJournalStore store_;
    std::function<bool()> idle_;
    bool failed_=false;
    std::unique_ptr<NativeLearningEngine> engine_;
    std::unique_ptr<NativeLearningBridgeEndpoint> endpoint_; // Destroy endpoint first.
};
}
#endif
