/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.translation;

import java.io.*;
import java.util.*;

/** Original SentencePiece BPE scores, exact vocabulary IDs and original normalization data. */
public final class MultilingualTokenizer {
    private static final class Piece { final int id; final float score; Piece(int id, float score) { this.id = id; this.score = score; } }
    private static final class Symbol { String text; int previous, next, version; boolean active = true; Symbol(String text, int previous, int next) { this.text = text; this.previous = previous; this.next = next; } }
    private static final class Merge {
        final int left, right, leftVersion, rightVersion; final float score;
        Merge(int left, int right, int leftVersion, int rightVersion, float score) { this.left = left; this.right = right; this.leftVersion = leftVersion; this.rightVersion = rightVersion; this.score = score; }
    }
    private final Map<String, Piece> source = new HashMap<>();
    private final Map<String, Integer> vocabulary = new HashMap<>();
    private final String[] pieces;
    private final SentencePieceNormalizer normalizer;
    private int maxPiece;
    private MultilingualTokenizer(String[] pieces, SentencePieceNormalizer normalizer) { this.pieces = pieces; this.normalizer = normalizer; }

    public static MultilingualTokenizer read(Reader vocabulary, InputStream normalization) throws IOException {
        List<String> pieces = new ArrayList<>(); List<Float> scores = new ArrayList<>();
        try (BufferedReader input = new BufferedReader(vocabulary)) {
            String line;
            while ((line = input.readLine()) != null) {
                int separator = line.lastIndexOf('\t'); if (separator < 0 || pieces.size() >= 256112) throw new IOException("Invalid BPE vocabulary");
                pieces.add(line.substring(0, separator));
                try { scores.add(Float.parseFloat(line.substring(separator + 1))); }
                catch (NumberFormatException error) { throw new IOException("Invalid BPE score", error); }
            }
        }
        if (pieces.size() < 128112 || !pieces.get(2).equals("</s>") || !pieces.get(3).equals("<unk>")) throw new IOException("Incompatible BPE vocabulary");
        MultilingualTokenizer tokenizer = new MultilingualTokenizer(pieces.subList(0, 128112).toArray(new String[0]), SentencePieceNormalizer.read(normalization));
        for (int id = 0; id < pieces.size(); id++) {
            String text = pieces.get(id); if (id < 128112) tokenizer.vocabulary.put(text, id); float score = scores.get(id);
            if ((id > 3 && id < 128004 || id >= 128112) && !Float.isNaN(score) && score != Float.POSITIVE_INFINITY && score != Float.NEGATIVE_INFINITY) {
                tokenizer.source.put(text, new Piece(id < 128112 ? id : 3, score)); tokenizer.maxPiece = Math.max(tokenizer.maxPiece, text.length());
            }
        }
        if (tokenizer.source.size() < 100000) throw new IOException("Incomplete BPE pieces");
        return tokenizer;
    }

    private void offer(List<Symbol> symbols, int left, PriorityQueue<Merge> queue) {
        if (left < 0) return; Symbol a = symbols.get(left); int right = a.next; if (right < 0) return; Symbol b = symbols.get(right);
        if (a.text.length() + b.text.length() > maxPiece) return;
        Piece piece = source.get(a.text + b.text);
        if (piece != null) queue.add(new Merge(left, right, a.version, b.version, piece.score));
    }

    public long[] encode(String text) {
        if (text.length() > 2000) throw new IllegalArgumentException("请将原文分成短句翻译。");
        List<Long> output = new ArrayList<>();
        for (String word : normalizer.normalize(text).split(" ")) {
            if (word.isEmpty()) continue; String value = "▁" + word; List<Symbol> symbols = new ArrayList<>();
            for (int position = 0; position < value.length();) {
                int cp = value.codePointAt(position), index = symbols.size(); position += Character.charCount(cp);
                symbols.add(new Symbol(new String(Character.toChars(cp)), index - 1, position == value.length() ? -1 : index + 1));
            }
            PriorityQueue<Merge> queue = new PriorityQueue<>((a, b) -> { int order = Float.compare(b.score, a.score); return order != 0 ? order : Integer.compare(a.left, b.left); });
            for (int index = 0; index < symbols.size(); index++) offer(symbols, index, queue);
            while (!queue.isEmpty()) {
                Merge merge = queue.remove(); Symbol left = symbols.get(merge.left), right = symbols.get(merge.right);
                if (!left.active || !right.active || left.next != merge.right || left.version != merge.leftVersion || right.version != merge.rightVersion) continue;
                left.text += right.text; left.next = right.next; left.version++; right.active = false; right.version++;
                if (left.next >= 0) symbols.get(left.next).previous = merge.left;
                offer(symbols, left.previous, queue); offer(symbols, merge.left, queue);
            }
            StringBuilder unknown = new StringBuilder();
            for (int index = 0; index >= 0; index = symbols.get(index).next) {
                Symbol symbol = symbols.get(index); Piece piece = source.get(symbol.text);
                if (piece == null) unknown.append(symbol.text);
                else {
                    if (unknown.length() != 0) { output.add((long) vocabulary.getOrDefault(unknown.toString(), 3)); unknown.setLength(0); }
                    output.add((long) piece.id);
                }
            }
            if (unknown.length() != 0) output.add((long) vocabulary.getOrDefault(unknown.toString(), 3));
        }
        output.add(2L); long[] result = new long[output.size()]; for (int index = 0; index < result.length; index++) result[index] = output.get(index); return result;
    }

    public String decode(long[] ids) {
        StringBuilder text = new StringBuilder(); for (long id : ids) if (id > 3 && id < 128004) text.append(pieces[(int) id]);
        return text.toString().replace('▁', ' ').trim();
    }
}
