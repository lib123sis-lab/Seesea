cmake_minimum_required(VERSION 3.22)
project(seesea_hy LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
add_compile_options("-ffile-prefix-map=${LLAMA_SRC}=llama.cpp"
                    "-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=hy-native"
                    "-ffile-prefix-map=${CMAKE_CURRENT_BINARY_DIR}=out"
                    "-ffile-prefix-map=${CMAKE_ANDROID_NDK}=ndk")
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
foreach(name BUILD_SHARED_LIBS LLAMA_BUILD_COMMON LLAMA_BUILD_TOOLS LLAMA_BUILD_EXAMPLES LLAMA_BUILD_TESTS LLAMA_BUILD_SERVER LLAMA_BUILD_APP GGML_OPENMP GGML_NATIVE GGML_LLAMAFILE GGML_AVX GGML_AVX2 GGML_FMA GGML_F16C GGML_BMI2 GGML_CPU_REPACK LLAMA_OPENSSL)
  set(${name} OFF CACHE BOOL "" FORCE)
endforeach()
add_subdirectory("${LLAMA_SRC}" llama EXCLUDE_FROM_ALL)
add_library(seesea_hy SHARED hy.cpp)
target_link_libraries(seesea_hy PRIVATE llama)
target_link_options(seesea_hy PRIVATE -Wl,--exclude-libs,ALL -Wl,--gc-sections -Wl,-s)
if(VOICE_EDIT_BYTES)
    target_compile_definitions(seesea_hy PRIVATE VOICE_EDIT_BYTES=${VOICE_EDIT_BYTES})
    set_target_properties(seesea_hy PROPERTIES OUTPUT_NAME seesea_edit)
endif()
add_executable(probe EXCLUDE_FROM_ALL hy.cpp)
target_compile_definitions(probe PRIVATE HY_CLI)
target_link_libraries(probe PRIVATE llama)

# Hy-MT2 STQ1_0 predates upstream Q2_0. In the single hash-pinned model
# tensor ID 42 is STQ1_0, but PR 22836 assigned 43 after Q2_0 landed.
file(READ "${LLAMA_SRC}/ggml/src/gguf.cpp" reader)
set(anchor "ok = ok && gr.read(info.t.type);")
string(REPLACE "${anchor}" "${anchor} if (ok && int(info.t.type) == 42) info.t.type = GGML_TYPE_STQ1_0;" adapted "${reader}")
if(reader STREQUAL adapted)
    message(FATAL_ERROR "Unknown GGUF reader")
endif()
# GGUF padding is relative to the asset, while llama.cpp tensor offsets
# must stay absolute for the APK-backed file mapping.
string(REPLACE "if (n_tensors > 0 && !gr.seek(GGML_PAD(gr.tell(), ctx->alignment)))"
               "if (n_tensors > 0 && !gr.seek(origin + GGML_PAD(gr.tell() - origin, ctx->alignment)))" adapted "${adapted}")
string(REPLACE "gguf_init_from_reader(const struct gguf_reader & gr, struct gguf_init_params params) {"
               "gguf_init_from_reader(const struct gguf_reader & gr, struct gguf_init_params params) { const auto origin = gr.tell();" adapted "${adapted}")
string(REPLACE "reader.offset, gguf_reader::file_remain(file)" "reader.offset, reader.offset ? 398068896ULL : gguf_reader::file_remain(file)" adapted "${adapted}")
if(NOT adapted MATCHES "origin = gr.tell" OR NOT adapted MATCHES "gr.tell.. - origin" OR NOT adapted MATCHES "398068896ULL")
    message(FATAL_ERROR "Unknown GGUF slice reader")
endif()
if(VOICE_EDIT_BYTES)
    string(REPLACE "398068896ULL" "${VOICE_EDIT_BYTES}ULL" adapted "${adapted}")
endif()
file(CONFIGURE OUTPUT "${CMAKE_CURRENT_BINARY_DIR}/hy-gguf.cpp" CONTENT "@adapted@" @ONLY)
get_target_property(sources ggml-base SOURCES)
list(REMOVE_ITEM sources "gguf.cpp")
set_property(TARGET ggml-base PROPERTY SOURCES ${sources} "${CMAKE_CURRENT_BINARY_DIR}/hy-gguf.cpp")

# Do not MAP_POPULATE the entire APK. Align the containing CPU buffer
# down to 32 bytes, never the individual tensor offsets.
file(READ "${LLAMA_SRC}/src/llama-model.cpp" model)
string(REPLACE "ml.init_mappings(true," "ml.init_mappings(false," model "${model}")
string(REPLACE "ml.get_mapping_range(&first, &last, &addr, idx, ctx);"
               "ml.get_mapping_range(&first, &last, &addr, idx, ctx); if (first < last) first &= ~size_t(31);" model "${model}")
if(NOT model MATCHES "ml.init_mappings.false" OR NOT model MATCHES "first &= ~size_t")
    message(FATAL_ERROR "Unknown model buffer loader")
endif()
file(CONFIGURE OUTPUT "${CMAKE_CURRENT_BINARY_DIR}/hy-model.cpp" CONTENT "@model@" @ONLY)
get_target_property(model_sources llama SOURCES)
list(REMOVE_ITEM model_sources "llama-model.cpp")
set_property(TARGET llama PROPERTY SOURCES ${model_sources} "${CMAKE_CURRENT_BINARY_DIR}/hy-model.cpp")

# Built explicitly for isolated embedding experiments. Never part of the APK.
add_executable(hy_rows EXCLUDE_FROM_ALL hy_rows.cpp)
target_link_libraries(hy_rows PRIVATE ggml-base)
