// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

import static java.util.Arrays.asList;
import static org.junit.Assert.*;

public class InkLineScoresTest {
    @Test public void sameStrokesInRegroupedLineReuseBothModelsInOrder() {
        InkLineScores cache = new InkLineScores();
        float[][] a = {{0, 1}}, b = {{2, 3}}, c = {{4, 5}};
        float[] path = {1}, raster = {2};
        List<float[][]> original = new ArrayList<>(asList(a, b, c));
        cache.put(original.subList(0, 2), path, raster);
        original.clear();
        List<float[][]> regrouped = asList(c, a, b).subList(1, 3);
        assertSame(path, cache.get(regrouped).path);
        assertSame(raster, cache.get(regrouped).image);
        assertNull(cache.get(asList(b, a)));
        assertNull(cache.get(asList(a.clone(), b)));
        cache.clear();
        assertNull(cache.get(regrouped));
    }

    @Test public void noGrowthPastLineLimit() {
        InkLineScores cache = new InkLineScores();
        for (int i = 0; i < InkLineSegments.MAX_GLYPHS; i++)
            cache.put(asList(new float[1][2], new float[1][2]), new float[1], new float[1]);
        List<float[][]> extra = asList(new float[1][2], new float[1][2]);
        cache.put(extra, new float[1], new float[1]);
        assertNull(cache.get(extra));
        cache.clear();
        cache.put(extra, new float[1], new float[1]);
        assertNotNull(cache.get(extra));
    }
}
