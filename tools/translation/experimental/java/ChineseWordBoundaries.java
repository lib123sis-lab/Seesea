/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.translation;

import java.io.*;

/** Lifecycle-owned compact frequency DAG. Inserts boundaries; never rewrites source characters. */
public final class ChineseWordBoundaries {
    private final int[] first;
    private final char[] count, letters;
    private final float[] scores;
    private final float unknown;
    private final int maxWord;

    private ChineseWordBoundaries(int nodes, float unknown, int maxWord) {
        first = new int[nodes]; count = new char[nodes]; letters = new char[nodes]; scores = new float[nodes];
        this.unknown = unknown; this.maxWord = maxWord;
    }

    public static ChineseWordBoundaries read(InputStream stream) throws IOException {
        DataInputStream input = new DataInputStream(new BufferedInputStream(stream));
        if (input.readInt() != 0x43574231) throw new IOException("Invalid Chinese boundary header");
        int nodes = input.readInt(); float minimum = input.readFloat(); int maxWord = input.readInt();
        if (nodes < 2 || nodes > 2_000_000 || Float.isNaN(minimum) || minimum >= 0 || minimum == Float.NEGATIVE_INFINITY || maxWord < 1 || maxWord > 256)
            throw new IOException("Invalid Chinese boundary dimensions");
        ChineseWordBoundaries dictionary = new ChineseWordBoundaries(nodes, minimum, maxWord);
        for (int index = 0; index < nodes; index++) {
            int first = input.readInt(); int count = input.readUnsignedShort(); char letter = input.readChar(); float score = input.readFloat();
            if ((count == 0 && first != 0) || (count != 0 && (first <= index || first > nodes - count)) || Float.isNaN(score) || score >= 0)
                throw new IOException("Invalid Chinese boundary node");
            dictionary.first[index] = first; dictionary.count[index] = (char) count;
            dictionary.letters[index] = letter; dictionary.scores[index] = score;
        }
        if (input.read() != -1) throw new IOException("Unexpected Chinese boundary bytes");
        for (int index = 0; index < nodes; index++)
            for (int child = dictionary.first[index] + 1; child < dictionary.first[index] + dictionary.count[index]; child++)
                if (dictionary.letters[child - 1] >= dictionary.letters[child]) throw new IOException("Unsorted Chinese boundary children");
        return dictionary;
    }

    private int child(int parent, char letter) {
        int low = first[parent], high = low + count[parent] - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            if (letters[middle] < letter) low = middle + 1;
            else if (letters[middle] > letter) high = middle - 1;
            else return middle;
        }
        return -1;
    }

    private static boolean han(char c) { return (c >= '\u3400' && c <= '\u9fff') || (c >= '\uf900' && c <= '\ufaff'); }

    public String prepare(String text) {
        if (text.length() > 2000) throw new IllegalArgumentException("请将原文分成短句翻译。");
        StringBuilder result = new StringBuilder(text.length() + 32);
        for (int start = 0; start < text.length();) {
            if (!han(text.charAt(start))) { result.append(text.charAt(start++)); continue; }
            int end = start + 1;
            while (end < text.length() && han(text.charAt(end))) end++;
            appendWords(text, start, end, result); start = end;
        }
        return result.toString();
    }

    private void appendWords(String text, int start, int end, StringBuilder output) {
        int length = end - start; double[] best = new double[length + 1]; int[] next = new int[length];
        for (int position = length - 1; position >= 0; position--) {
            best[position] = unknown + best[position + 1]; next[position] = position + 1;
            int node = 0;
            for (int finish = position; finish < length && finish - position < maxWord; finish++) {
                node = child(node, text.charAt(start + finish)); if (node < 0) break;
                if (scores[node] != Float.NEGATIVE_INFINITY) {
                    double candidate = scores[node] + best[finish + 1];
                    if (candidate >= best[position]) { best[position] = candidate; next[position] = finish + 1; }
                }
            }
        }
        for (int position = 0; position < length; position = next[position]) {
            if (position != 0) output.append(' ');
            output.append(text, start + position, start + next[position]);
        }
    }
}
