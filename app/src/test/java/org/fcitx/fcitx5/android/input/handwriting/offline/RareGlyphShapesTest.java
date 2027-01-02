// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import org.junit.Test;
import java.io.*;
import java.util.*;
import static org.junit.Assert.*;

public class RareGlyphShapesTest {
    private static List<float[][]> cross(float x, float y, float scale) {
        return Arrays.asList(
                new float[][]{{x, y + scale/2}, {x + scale, y + scale/2}},
                new float[][]{{x + scale/2, y}, {x + scale/2, y + scale}});
    }

    @Test public void corruptOrTruncatedShapeTablesFailClosed() {
        for (byte[] b : new byte[][]{
                {}, {0,0,0,0}, {'R','G','S','1',0,0,0,0},
                {'R','G','S','1',0,0,0,1,0,0,0x4e,0}
        }) {
            try {
                new RareGlyphShapes(new ByteArrayInputStream(b));
                fail("accepted invalid data");
            } catch (IOException expected) {
                // Recoverable at the optional asset boundary.
            }
        }
    }

    @Test public void geometryPreservesCodesOrderAndTransformInvariance() throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(data);
        out.writeInt(0x52475331);
        out.writeInt(2);
        for (int cp : new int[] {0x5341, 0x20000}) {
            out.writeInt(cp);
            byte[] bytes = new byte[59];
            for (int i = 0; i < 81; i++) {
                boolean center = i / 9 == 4 || i % 9 == 4;
                if (center == (cp == 0x5341)) bytes[i / 2] |= (byte)((i % 2 == 0) ? 0xf0 : 0x0f);
            }
            out.write(bytes);
        }
        RareGlyphShapes glyphs = new RareGlyphShapes(new ByteArrayInputStream(data.toByteArray()));
        List<float[][]> lines = cross(0, 0, 1);
        float match = glyphs.score(0x5341, lines);
        assertTrue(match > glyphs.score(0x20000, lines));
        assertTrue(match > 0 && match <= 1);
        assertEquals(-1f, glyphs.score(0x20001, lines), 0f);
        assertEquals(-1f, glyphs.score(0x5341, Collections.emptyList()), 0f);
        assertEquals(-1f, glyphs.score(0x5341,
                Collections.singletonList(new float[][]{{Float.NaN,0}})), 0f);
        Collections.reverse(lines);
        assertEquals(match, glyphs.score(0x5341, lines), .0001f);
        assertEquals(match, glyphs.score(0x5341, cross(103, 14, 201)), .0001f);
        RareGlyphShapes.Prepared prepared = RareGlyphShapes.prepare(lines);
        assertArrayEquals(new int[]{0x5341, 0x20000}, glyphs.nearest(prepared, 5));
        assertEquals(match, glyphs.scorePrepared(0x5341, prepared), 0f);
    }
}

