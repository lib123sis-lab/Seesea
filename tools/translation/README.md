# Offline direct-translation development checks

This directory is experimental and is not an Android source set. None of its
models or resources is registered as an available app language pack. Translation
must use Chinese and the selected language in one pass, with no pivot language.

Run the lightweight offline gates (Python 3.12+, JDK 17):

```sh
python tools/translation/check_direct_resources.py
python tools/ci/run_v056_host_tests.py
```

The first command rebuilds the Chinese frequency trie and compares its exact
bytes, verifies generated tokenizer hashes, and checks the 100 readable JSON
sentences against the inference TSV. This does not execute models or certify
semantic quality. The Java host runner checks the real trie and all 68 exact
original SentencePiece BPE ID/normalization golden cases alongside existing tests.

Rebuild the trie:

```sh
python tools/translation/build_chinese_boundaries.py --source data/translation/chinese-boundaries/dict.txt --output work/chinese-boundaries.bin
```

For tokenizer rebuilding only, install development dependencies
`sentencepiece==0.2.1` and `protobuf==6.33.0`. Obtain the three original files
listed in `prepare_multilingual_tokenizer.py` from
`https://huggingface.co/casawolice/small100-onnx/tree/5c2c73ac70bee9c58f5a7ac5e84a36bee25db8ee`.
The builder rejects a different SHA256; do not substitute a newer revision.

```sh
python tools/translation/prepare_multilingual_tokenizer.py --resources work/fixed-small100-source --output work/rebuilt-small100 --goldens work/multilingual-tokenizer-goldens.tsv
```

Full inference additionally needs the exact weights recorded in
`docs/development-v058/direct-translation-research/results.json`, and ONNX
Runtime Java 1.22.0. Compile the four experimental Java files and
`tests/translation/MultilingualModelHostTest.java` with that JAR. The host main
arguments are a local ONNX weights directory, `data/translation` directory and TSV.
See the host main for the named encoder/decoder files. The 100-case regression
currently **fails**; preserve that result. The 20-case smoke subset passed but
does not supersede the larger failed gate. Do not add a CI skip or assert that
these directions are ready based on compilation or a few sentences.

The original dictionary, BPE data, notices and source hashes are under
`data/translation/`. No user text, credentials, private keys or remote inference
service is involved in these tests.
