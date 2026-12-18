// SPDX-License-Identifier: LGPL-2.1-or-later
#ifndef FCITX5_ANDROID_NATIVE_LEARNING_CLIENT_H
#define FCITX5_ANDROID_NATIVE_LEARNING_CLIENT_H
#include "native_learning_c_api.h"
#include <dlfcn.h>
#include <string>
#include <cstring>
// Resolve the exact already-loaded pinyin DSO; its symbols are RTLD_LOCAL.
// No addon is loaded just to query C2; an old/missing library stays unavailable.
class NativeLearningClient {
public:
    ~NativeLearningClient(){reset();}
    void setLibrary(std::string path){reset();path_=std::move(path);}
    void reset(){take_=nullptr;withdraw_=nullptr;if(handle_)dlclose(handle_);handle_=nullptr;}
    bool take(FcitxAndroidC2ReceiptV1 &receipt,const unsigned char context[16],const std::string &visible) {
        if(!resolve())return false;
        FcitxAndroidC2ReceiptV1 value{};
        if(take_(1,&value,sizeof(value),context)!=FCITX_ANDROID_C2_SUCCESS)return false;
        if(value.abiVersion!=1 || value.structSize!=sizeof(value) || value.flags!=1 ||
           value.id==0 || value.id>INT64_MAX || value.query[64]!=0 || value.word[48]!=0 ||
           std::string(value.word)!=visible)return false;
        receipt=value;return true;
    }
    int withdraw(const unsigned char epoch[16],const uint64_t *ids,uint32_t count) {
        return resolve()?withdraw_(1,epoch,ids,count):FCITX_ANDROID_C2_UNAVAILABLE;
    }
private:
    using Take=decltype(&fcitx_android_c2_take_receipt_v1);
    using Withdraw=decltype(&fcitx_android_c2_withdraw_v1);
    bool resolve() {
        if(take_ && withdraw_)return true;
        if(path_.empty())return false;
        handle_=dlopen(path_.c_str(),RTLD_NOW|RTLD_NOLOAD);
        if(!handle_)return false;
        take_=reinterpret_cast<Take>(dlsym(handle_,"fcitx_android_c2_take_receipt_v1"));
        withdraw_=reinterpret_cast<Withdraw>(dlsym(handle_,"fcitx_android_c2_withdraw_v1"));
        if(!take_ || !withdraw_){reset();return false;}
        return true;
    }
    std::string path_;
    void *handle_=nullptr;
    Take take_=nullptr;
    Withdraw withdraw_=nullptr;
};
#endif
