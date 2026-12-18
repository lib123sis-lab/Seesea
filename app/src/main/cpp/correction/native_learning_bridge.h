// SPDX-License-Identifier: LGPL-2.1-or-later
#ifndef FCITX5_ANDROID_NATIVE_LEARNING_BRIDGE_H
#define FCITX5_ANDROID_NATIVE_LEARNING_BRIDGE_H
#include "native_learning_c_api.h"
#include "native_learning_engine.h"
#include <thread>
namespace fcitx::android::correction {
class NativeCommitReceiptScope {
public:
    struct Control;
    NativeCommitReceiptScope(const NativeLearningReceipt &receipt, const unsigned char context[16]);
    ~NativeCommitReceiptScope();
    NativeCommitReceiptScope(const NativeCommitReceiptScope &)=delete;
    NativeCommitReceiptScope &operator=(const NativeCommitReceiptScope &)=delete;
private:
    friend int ::fcitx_android_c2_take_receipt_v1(uint32_t,FcitxAndroidC2ReceiptV1*,uint32_t,const unsigned char*);
    std::shared_ptr<Control> state_;
    std::thread::id ownerThread_;
};
class NativeLearningBridgeEndpoint {
public:
    struct Control;
    using Handler=std::function<int(const NativeLearningGeneration::Epoch &,const std::vector<std::uint64_t> &)>;
    explicit NativeLearningBridgeEndpoint(Handler handler);
    ~NativeLearningBridgeEndpoint();
    NativeLearningBridgeEndpoint(const NativeLearningBridgeEndpoint &)=delete;
    NativeLearningBridgeEndpoint &operator=(const NativeLearningBridgeEndpoint &)=delete;
private:
    friend int ::fcitx_android_c2_withdraw_v1(uint32_t,const unsigned char*,const uint64_t*,uint32_t);
    std::shared_ptr<Control> state_;
    std::thread::id ownerThread_;
};
}
#endif
