// SPDX-License-Identifier: LGPL-2.1-or-later
#include "ggml.h"
#include <cstdio>
#include <cstdlib>
#include <vector>

// Input is a sequence of 2048-wide Q6_K rows without a GGUF header.
int main(int argc, char **argv) {
    if (argc != 2) return 1;
    const int bits = std::atoi(argv[1]);
    if (bits != 3 && bits != 4) return 1;
    const auto type = bits == 3 ? GGML_TYPE_Q3_K : GGML_TYPE_Q4_K;
    const auto decode = ggml_get_type_traits(GGML_TYPE_Q6_K)->to_float;
    const auto encode = ggml_get_type_traits(type)->from_float_ref;
    if (!decode || !encode) return 2;
    constexpr int width = 2048;
    std::vector<unsigned char> in(ggml_row_size(GGML_TYPE_Q6_K, width));
    std::vector<unsigned char> out(ggml_row_size(type, width));
    float row[width];
    while (size_t n = fread(in.data(), 1, in.size(), stdin)) {
        if (n != in.size()) return 3;
        decode(in.data(), row, width);
        encode(row, out.data(), width);
        if (fwrite(out.data(), 1, out.size(), stdout) != out.size()) return 4;
    }
    return ferror(stdin) || fflush(stdout) != 0;
}
