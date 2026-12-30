// SPDX-License-Identifier: LGPL-2.1-or-later
// Two or four adjacent prompt columns use one unpack of each STQ1_0
// weight row. All accumulation stays integral within each 256-value
// block. Add the scaled blocks in exactly the scalar kernel's order.
#include <arm_neon.h>

#ifdef __ARM_FEATURE_DOTPROD
#define PROMPT_FN seesea_prompt_dot
#else
#define PROMPT_FN seesea_prompt_neon
#endif

static inline uint8x16_t stq_slots(const uint8_t *packed, const uint8_t *sign) {
    const uint8x8_t pair = vld1_u8(packed);
    const uint8x16_t slots = vcombine_u8(
        vzip1_u8(vand_u8(pair, vdup_n_u8(15)), vshr_n_u8(pair, 4)),
        vzip2_u8(vand_u8(pair, vdup_n_u8(15)), vshr_n_u8(pair, 4)));
    const uint8x8_t masks = {1,2,4,8,16,32,64,128};
    const uint8x16_t bits = vcombine_u8(vdup_n_u8(sign[0]), vdup_n_u8(sign[1]));
    const uint8x16_t negative = vtstq_u8(bits, vcombine_u8(masks, masks));
    return vorrq_u8(slots, vandq_u8(negative, vdupq_n_u8(16)));
}

static inline __attribute__((always_inline))
void prompt_group(int n, float *out, size_t stride, const block_stq1_0 *x,
                  const block_q8_K *y, size_t step, int columns) {
    const int blocks = n / QK_K;
    float total[4] = {0};
    const uint8x16x2_t table = vld1q_u8_x2(stq1_0_codebook);
    for (int i=0; i<blocks; ++i) {
#ifdef __ARM_FEATURE_DOTPROD
        int32x4_t sum[4] = {0};
#else
        // Each lane sums 32 products of {-1,0,1} by signed bytes.
        int16x8_t sum[4] = {0};
#endif
        for (int g=0; g<4; ++g) {
            const uint8x16_t index = stq_slots(x[i].qs+8*g, x[i].sign+2*g);
            uint8x16_t packed = vqtbl2q_u8(table, index);
#pragma clang loop unroll(full)
            for (int j=0; j<4; ++j) {
                const int8x16_t weights = vsubq_s8(vreinterpretq_s8_u8(vandq_u8(packed, vdupq_n_u8(3))),vdupq_n_s8(1));
                packed = vshrq_n_u8(packed, 2);
                for (int col=0; col<columns; ++col) {
                    const int8x16_t values = vld1q_s8(y[i+col*step].qs+g*64+j*16);
#ifdef __ARM_FEATURE_DOTPROD
                    sum[col] = vdotq_s32(sum[col], weights, values);
#else
                    sum[col] = vmlal_s8(sum[col], vget_low_s8(weights), vget_low_s8(values));
                    sum[col] = vmlal_high_s8(sum[col], weights, values);
#endif
                }
            }
        }
        __fp16 scale;
        __builtin_memcpy(&scale, &x[i].d, sizeof(scale));
        for (int col=0; col<columns; ++col) {
#ifdef __ARM_FEATURE_DOTPROD
            int32_t value = vaddvq_s32(sum[col]);
#else
            int32_t value = vaddlvq_s16(sum[col]);
#endif
            total[col] += ((float)scale * y[i+col*step].d) * (float)value;
        }
    }
    for (int col=0; col<columns; ++col) out[col*stride] = total[col];
}

void PROMPT_FN(int n, float *out, size_t stride, const void *x, const void *y, int columns) {
    // ggml's contiguous Q8_K scratch rows contain n/QK_K blocks.
    if (columns == 4) prompt_group(n, out, stride, x, y, n/QK_K, 4);
    else prompt_group(n, out, stride, x, y, n/QK_K, 2);
}
#undef PROMPT_FN

