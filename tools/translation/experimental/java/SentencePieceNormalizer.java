/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.translation;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** nmt_nfkc trie traversal adapted from SentencePiece, Copyright 2016 Google Inc., Apache-2.0. */
final class SentencePieceNormalizer {
    private final int[] trie;
    private final byte[] replacements;
    private SentencePieceNormalizer(int[] trie, byte[] replacements) { this.trie = trie; this.replacements = replacements; }
    static SentencePieceNormalizer read(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int count;
        while ((count = input.read(buffer)) != -1) {
            if (bytes.size() + count > 1048576) throw new IOException("Oversized normalization data");
            bytes.write(buffer, 0, count);
        }
        byte[] raw = bytes.toByteArray(); if (raw.length < 4) throw new IOException("Missing normalization trie");
        ByteBuffer data = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN); int size = data.getInt();
        if (size < 1024 || size % 1024 != 0 || size > raw.length - 5) throw new IOException("Invalid normalization trie");
        int[] trie = new int[size / 4]; for (int index = 0; index < trie.length; index++) trie[index] = data.getInt();
        return new SentencePieceNormalizer(trie, Arrays.copyOfRange(raw, size + 4, raw.length));
    }
    private static int offset(int value) { return (value >>> 10) << ((value & 0x200) >>> 6); }
    String normalize(String text) {
        byte[] input = text.getBytes(StandardCharsets.UTF_8); ByteArrayOutputStream result = new ByteArrayOutputStream();
        for (int start = 0; start < input.length;) {
            int node = offset(trie[0]), matched = 0, replacement = -1;
            for (int position = start; position < input.length; position++) {
                node ^= input[position] & 255; if (node >= trie.length) break;
                int value = trie[node]; if ((value & 0x800000ff) != (input[position] & 255)) break;
                node ^= offset(value);
                if ((value & 0x100) != 0) { matched = position - start + 1; replacement = trie[node] & 0x7fffffff; }
            }
            if (matched > 0) {
                for (int index = replacement; index < replacements.length && replacements[index] != 0; index++) result.write(replacements[index]);
                start += matched;
            } else {
                int first = input[start] & 255, length = first < 128 ? 1 : first < 224 ? 2 : first < 240 ? 3 : 4;
                length = Math.min(length, input.length - start); result.write(input, start, length); start += length;
            }
        }
        return new String(result.toByteArray(), StandardCharsets.UTF_8).replaceAll(" +", " ").trim();
    }
}
