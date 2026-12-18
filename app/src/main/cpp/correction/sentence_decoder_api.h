// SPDX-License-Identifier: LGPL-2.1-or-later
#pragma once
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
typedef struct FcitxAndroidSentenceResultV1 {
    uint32_t count;
    char words[8][97];
    float scores[8];
} FcitxAndroidSentenceResultV1;

enum {
    FCITX_ANDROID_SENTENCE_STANDARD = 1,
    FCITX_ANDROID_SENTENCE_ALTERNATIVES = 2,
};
// Engine-thread only; returns 1 on success, 0 when unavailable, -1 on invalid input.
int fcitx_android_sentence_candidates_v1(uint32_t version, const char *query,
    uint32_t queryBytes, FcitxAndroidSentenceResultV1 *result, uint32_t resultBytes);
#ifdef __cplusplus
}
#endif
