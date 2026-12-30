// SPDX-License-Identifier: LGPL-2.1-or-later
#define GGML_COMMON_DECL_C
#define GGML_COMMON_IMPL_C
#include "ggml-common.h"
#include <stddef.h>
#include <sys/auxv.h>
#include <asm/hwcap.h>

#define DOT_ARGS int n, float *s, size_t bs, const void *vx, size_t bx, const void *vy, size_t by, int nrc
typedef void (*dot_fn)(DOT_ARGS);
extern void seesea_stq_neon(DOT_ARGS);
extern void seesea_stq_dot(DOT_ARGS);
extern void seesea_q4_neon(DOT_ARGS);
extern void seesea_q4_dot(DOT_ARGS);

#include "stq-prompt.h"
typedef void (*prompt_fn)(int, float *, size_t, const void *, const void *, int);
extern void seesea_prompt_dot(int, float *, size_t, const void *, const void *, int);
static prompt_fn prompt_kernel = seesea_prompt_neon;

// Keep this file at the baseline ISA, including the loader-time feature check.
static dot_fn selected = seesea_stq_neon;
static dot_fn projection = seesea_q4_neon;
__attribute__((constructor)) static void select_dot(void) {
    if ((getauxval(AT_HWCAP) & HWCAP_ASIMDDP) != 0) {
        selected = seesea_stq_dot;
        projection = seesea_q4_dot;
        prompt_kernel = seesea_prompt_dot;
    }
}

void ggml_vec_dot_stq1_0_q8_K(DOT_ARGS) {
    selected(n, s, bs, vx, bx, vy, by, nrc);
}

void ggml_vec_dot_q4_K_q8_K(DOT_ARGS) {
    projection(n, s, bs, vx, bx, vy, by, nrc);
}

#ifdef TEST_DISPATCH
int using_q4_dot(void) { return projection == seesea_q4_dot; }
int using_dot(void) { return selected == seesea_stq_dot; }
#endif

void seesea_prompt(int n, float *out, size_t stride, const void *x, const void *y, int columns) {
    prompt_kernel(n, out, stride, x, y, columns);
}
