// SPDX-License-Identifier: LGPL-2.1-or-later
#ifndef FCITX5_ANDROID_NATIVE_LEARNING_C_API_H
#define FCITX5_ANDROID_NATIVE_LEARNING_C_API_H
#include <stdint.h>
#include <stddef.h>
#if defined(__GNUC__)
#define FCITX_ANDROID_C2_EXPORT __attribute__((visibility("default")))
#else
#define FCITX_ANDROID_C2_EXPORT
#endif
#ifdef __cplusplus
extern "C" {
#endif
enum {
    FCITX_ANDROID_C2_UNAVAILABLE=0, FCITX_ANDROID_C2_SUCCESS=1,
    FCITX_ANDROID_C2_BUSY=2, FCITX_ANDROID_C2_NOT_FOUND=3,
    FCITX_ANDROID_C2_INVALID=-1, FCITX_ANDROID_C2_PAUSED=-2
};
typedef struct FcitxAndroidC2ReceiptV1 {
    uint32_t abiVersion;
    uint32_t structSize;
    uint64_t id;
    unsigned char epoch[16];
    unsigned char context[16];
    uint32_t flags;
    char query[65];
    char word[49];
} FcitxAndroidC2ReceiptV1;
// Same Fcitx thread only. Success consumes the receipt once inside the exact
// commit scope. Failure leaves out untouched. No C++ object crosses this ABI.
FCITX_ANDROID_C2_EXPORT int fcitx_android_c2_take_receipt_v1(
    uint32_t version, FcitxAndroidC2ReceiptV1 *out, uint32_t capacity,
    const unsigned char context[16]);
FCITX_ANDROID_C2_EXPORT int fcitx_android_c2_withdraw_v1(
    uint32_t version, const unsigned char epoch[16],
    const uint64_t *ids, uint32_t count);
#ifdef __cplusplus
}
static_assert(sizeof(FcitxAndroidC2ReceiptV1)==168, "C2 ABI layout changed");
static_assert(offsetof(FcitxAndroidC2ReceiptV1,id)==8, "C2 ABI ID offset changed");
#endif
#endif
