// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.util.ArrayList;
import java.util.List;

/** Count only. Matching the label length does not imply correct character recognition. */
public final class InkLineCount {
    public static void main(String[] args) throws Exception {
        int[][] matrix = new int[7][InkLineSegments.MAX_GLYPHS + 1];
        try (DataInputStream input = new DataInputStream(new BufferedInputStream(System.in))) {
            int gold;
            while ((gold = input.readInt()) != 0) {
                int n = input.readInt();
                List<float[][]> ink = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    float[][] stroke = new float[input.readInt()][2];
                    for (float[] point : stroke) {
                        point[0] = input.readInt();
                        point[1] = input.readInt();
                    }
                    ink.add(stroke);
                }
                int[] ends = InkLineSegments.ends(ink);
                matrix[gold][ends == null ? 0 : ends.length]++;
            }
        }
        int correct = 0, total = 0;
        for (int i = 2; i <= 6; i++) {
            int count = java.util.Arrays.stream(matrix[i]).sum();
            System.out.printf("length=%d correct=%d samples=%d%n", i, matrix[i][i], count);
            correct += matrix[i][i];
            total += count;
        }
        if (total == 0) throw new IllegalArgumentException("No usable lines");
        System.out.printf("correct=%d total=%d%n", correct, total);
    }
}
