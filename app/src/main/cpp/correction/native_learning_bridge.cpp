// SPDX-License-Identifier: LGPL-2.1-or-later
#include "native_learning_bridge.h"
#include <atomic>
#include <mutex>
namespace fcitx::android::correction {
struct NativeCommitReceiptScope::Control {
    std::atomic<bool> active{true};
    std::shared_ptr<Control> previous;
    FcitxAndroidC2ReceiptV1 receipt;
    bool eligible=false;
    bool consumed=false; // Accessed only by the owner thread's TLS.
    Control() { std::memset(&receipt,0,sizeof(receipt)); }
};
struct NativeLearningBridgeEndpoint::Control {
    std::recursive_mutex mutex;
    std::atomic<bool> active{true};
    bool invoking=false;
    Handler handler;
    explicit Control(Handler value):handler(std::move(value)) {}
};
namespace {
// Scope controls retain a bounded live nesting chain, never object storage.
// The owner lazily skips revoked scopes after cross-thread destruction.
thread_local std::shared_ptr<NativeCommitReceiptScope::Control> currentScope;
void pruneScopes() {
    while (currentScope && !currentScope->active.load(std::memory_order_acquire))
        currentScope=currentScope->previous;
}
thread_local std::weak_ptr<NativeLearningBridgeEndpoint::Control> currentEndpoint;
}
NativeCommitReceiptScope::NativeCommitReceiptScope(
    const NativeLearningReceipt &receipt,const unsigned char context[16])
    : state_(std::make_shared<Control>()),
      ownerThread_(std::this_thread::get_id()) {
    pruneScopes();
    state_->previous=currentScope;
    currentScope=state_; // A protected inner scope suppresses inherited metadata.
    auto &out=state_->receipt;
    if (!context || !receipt.automaticEligible || !receipt.id ||
        receipt.query.empty() || receipt.query.size()>=sizeof(out.query) ||
        receipt.word.empty() || receipt.word.size()>=sizeof(out.word) ||
        !std::all_of(receipt.query.begin(),receipt.query.end(),[](unsigned char c){return c>='a' && c<='z';}) ||
        receipt.word.find('\0')!=std::string::npos || !fcitx::utf8::validate(receipt.word) ||
        std::all_of(receipt.epoch.begin(),receipt.epoch.end(),[](auto c){return !c;})) return;
    out.abiVersion=1;out.structSize=sizeof(out);out.id=receipt.id;
    std::copy(receipt.epoch.begin(),receipt.epoch.end(),out.epoch);
    std::copy(context,context+16,out.context);
    out.flags=1;
    std::copy(receipt.query.begin(),receipt.query.end(),out.query);
    std::copy(receipt.word.begin(),receipt.word.end(),out.word);
    state_->eligible=true;
}
NativeCommitReceiptScope::~NativeCommitReceiptScope() {
    state_->active.store(false,std::memory_order_release);
    if (std::this_thread::get_id()==ownerThread_ && currentScope==state_) pruneScopes();
}
NativeLearningBridgeEndpoint::NativeLearningBridgeEndpoint(Handler handler)
    :state_(std::make_shared<Control>(std::move(handler))),ownerThread_(std::this_thread::get_id()) {
    auto old=currentEndpoint.lock();
    if (!state_->handler || (old && old->active.load(std::memory_order_acquire)))
        throw std::logic_error("C2 endpoint already registered or invalid");
    currentEndpoint=state_;
}
NativeLearningBridgeEndpoint::~NativeLearningBridgeEndpoint() {
    // Wait for an owner callback before its surrounding engine may be freed.
    std::lock_guard<std::recursive_mutex> guard(state_->mutex);
    state_->active.store(false,std::memory_order_release);
    state_->handler={};
    if (std::this_thread::get_id()==ownerThread_ && currentEndpoint.lock()==state_) currentEndpoint.reset();
}
}
using namespace fcitx::android::correction;
extern "C" FCITX_ANDROID_C2_EXPORT int fcitx_android_c2_take_receipt_v1(
    uint32_t version,FcitxAndroidC2ReceiptV1 *out,uint32_t capacity,const unsigned char context[16]) {
    if (version!=1 || !out || capacity<sizeof(*out) || !context) return FCITX_ANDROID_C2_INVALID;
    auto endpoint=currentEndpoint.lock();
    pruneScopes();
    auto scope=currentScope;
    if (!endpoint || !endpoint->active.load(std::memory_order_acquire) ||
        !scope || !scope->active.load(std::memory_order_acquire) ||
        !scope->eligible || scope->consumed || std::memcmp(scope->receipt.context,context,16))
        return FCITX_ANDROID_C2_UNAVAILABLE;
    std::memcpy(out,&scope->receipt,sizeof(*out));
    scope->consumed=true;
    return FCITX_ANDROID_C2_SUCCESS;
}
extern "C" FCITX_ANDROID_C2_EXPORT int fcitx_android_c2_withdraw_v1(
    uint32_t version,const unsigned char epoch[16],const uint64_t *ids,uint32_t count) {
    if (version!=1 || !epoch || !ids || !count || count>256 ||
        std::all_of(epoch,epoch+16,[](auto c){return !c;})) return FCITX_ANDROID_C2_INVALID;
    auto endpoint=currentEndpoint.lock();
    if (!endpoint) return FCITX_ANDROID_C2_UNAVAILABLE;
    try {
        std::lock_guard<std::recursive_mutex> guard(endpoint->mutex);
        if (!endpoint->active.load(std::memory_order_acquire)) return FCITX_ANDROID_C2_UNAVAILABLE;
        if (endpoint->invoking) return FCITX_ANDROID_C2_BUSY;
        std::vector<std::uint64_t> batch;
        batch.reserve(count);
        for (uint32_t i=0;i<count;++i) {
            if (!ids[i] || std::find(batch.begin(),batch.end(),ids[i])!=batch.end())
                return FCITX_ANDROID_C2_INVALID;
            batch.push_back(ids[i]);
        }
        NativeLearningGeneration::Epoch identity;
        std::copy(epoch,epoch+16,identity.begin());
        auto handler=endpoint->handler; // Self-teardown cannot destroy the executing closure.
        struct CallingGuard {
            bool &value;
            explicit CallingGuard(bool &flag):value(flag){value=true;}
            ~CallingGuard(){value=false;}
        } calling(endpoint->invoking);
        return handler(identity,batch);
    } catch (...) { return FCITX_ANDROID_C2_PAUSED; }
}
