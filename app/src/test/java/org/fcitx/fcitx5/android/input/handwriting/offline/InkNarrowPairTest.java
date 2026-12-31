// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import org.junit.Test;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class InkNarrowPairTest {
    private static float[][] line(float x, float y, float x2, float y2) {
        return new float[][]{{x,y},{x2,y2}};
    }

    private static List<float[][]> fixture(float gap, float height) {
        float right = 40 + gap;
        return new ArrayList<>(Arrays.asList(
                line(0,0,0,100), line(8,14,40,22), line(10,50,32,75),
                line(right,0,right+40,height), line(right+7,0,right+8,height), line(right+10,11,right+17,24)));
    }

    @Test public void aUniqueGutterBetweenTwoFullHeightClustersIsScaleIndependent() {
        List<float[][]> ink = fixture(30, 86);
        for (int scale : new int[]{1,2,4}) {
            assertEquals(3, InkLineRepair.narrowCut(ink, 110 * scale, 100 * scale));
            for (float[][] stroke : ink) for (float[] pt : stroke) {
                pt[0] = 2 * pt[0] + 13;
                pt[1] = 2 * pt[1] - 7;
            }
        }
    }

    @Test public void neverSplitANormalLineOrDisconnectedRadical() {
        assertEquals(-1, InkLineRepair.narrowCut(fixture(56, 96), 136, 100));
        assertEquals(-1, InkLineRepair.narrowCut(fixture(30, 45), 110, 100));
        assertEquals(-1, InkLineRepair.narrowCut(fixture(13, 96), 93, 100));
        List<float[][]> crossed = fixture(30, 85);
        crossed.add(line(37,40,103,42));
        assertEquals(-1, InkLineRepair.narrowCut(crossed, 110, 100));
        List<float[][]> sparse = fixture(30, 97);
        sparse.remove(1);
        assertEquals(-1, InkLineRepair.narrowCut(sparse, 110, 100));
        assertEquals(-1, InkLineRepair.narrowCut(fixture(30, 80), Float.NaN, 100));
    }

    @Test public void competingGuttersAndSingleTallSideAreRejected() {
        List<float[][]> groups = new ArrayList<>();
        for (int x : new int[]{0, 57, 115}) {
            groups.add(line(x,0,x,100));
            groups.add(line(x,5,x+3,100));
            groups.add(line(x,10,x+4,66));
        }
        // Neither outer cluster has enough width to count as a word boundary.
        assertEquals(-1, InkLineRepair.narrowCut(groups,119,100));
        List<float[][]> two = fixture(45,100);
        two.add(3,line(62,0,62,100));
        assertEquals(-1, InkLineRepair.narrowCut(two,125,100));
    }

    @Test public void requireBothVotesAndLexicalEvidence() throws Exception {
        List<float[][]> ink=fixture(30,100);
        InkLineRepair.Predictor vote = s -> s.get(0) == ink.get(0) ? "明" : "星";
        assertEquals("明星", InkLineRepair.narrowPair(ink,3,vote,(a,b)->2.2,"明星"::equals));
        assertNull(InkLineRepair.narrowPair(ink,3,vote,(a,b)->3,word->false));
        for (double value : new double[]{0,.001,1.9,Double.NaN,Double.POSITIVE_INFINITY})
            assertNull(InkLineRepair.narrowPair(ink,3,vote,(a,b)->value,word->true));
        assertNull(InkLineRepair.narrowPair(ink,3,s->s.get(0)==ink.get(0)?"明":null,(a,b)->3,w->true));
    }

    @Test public void avoidExtraCallsAndPropagateCancellation() throws Exception {
        List<float[][]> ink=fixture(30,100);
        AtomicInteger calls=new AtomicInteger();
        InkLineRepair.Predictor abstain=s->{calls.incrementAndGet();return null;};
        assertNull(InkLineRepair.narrowPair(ink,-1,abstain,(a,b)->3,w->true));
        assertNull(InkLineRepair.narrowPair(ink,3,abstain,null,w->true));
        assertEquals(0,calls.get());
        assertNull(InkLineRepair.narrowPair(ink,3,abstain,(a,b)->3,w->true));
        assertEquals(1,calls.get());
        assertThrows(CancellationException.class,()->InkLineRepair.narrowPair(
                ink,3,s->{throw new CancellationException();},(a,b)->3,w->true));
    }
}
