// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;
import java.io.FileInputStream;
import java.util.*;
public final class DirectionBench {
    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        InkCentroids raster = args.length > 1 ? new InkCentroids(new FileInputStream(args[1])) : null;
        InkDirections model = new InkDirections(new FileInputStream(args[0]), raster);
        long loaded = System.nanoTime();
        List<float[][]> strokes = Arrays.asList(
            new float[][]{{0,0},{0,100}}, new float[][]{{0,0},{100,0},{100,100}},
            new float[][]{{0,50},{100,50}}, new float[][]{{50,0},{50,100}},
            new float[][]{{0,100},{100,100}});
        long[] times = new long[60];
        String glyph = "";
        for (int i=-10; i<times.length; i++) {
            long t = System.nanoTime();
            InkDirections.Match match = model.rank(strokes, () -> {});
            if (i>=0) times[i]=System.nanoTime()-t;
            glyph=match.words.get(0);
        }
        Arrays.sort(times);
        System.out.println("load_ms="+(loaded-start)/1e6+" p50_ms="+times[29]/1e6+
            " p95_ms="+times[56]/1e6+" glyph="+glyph);
    }
}
