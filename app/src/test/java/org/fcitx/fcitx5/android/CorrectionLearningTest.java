// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android;

import org.fcitx.fcitx5.android.data.learning.CorrectionLearning;
import org.junit.Test;
import java.util.Set;
import static org.junit.Assert.*;

public class CorrectionLearningTest {
    private static final CorrectionLearning.Snapshot BASE = new CorrectionLearning.Snapshot("今天", 0, 2);
    private static final CorrectionLearning.Snapshot WRONG = new CorrectionLearning.Snapshot("今天在见", 0, 4);
    private static final CorrectionLearning.Snapshot RIGHT = new CorrectionLearning.Snapshot("今天再见", 0, 4);
    private static void episode(CorrectionLearning c, long t) {
        c.committed("zaijian", "在见", BASE, WRONG, t, Set.of());
        c.editorChanged(BASE, t + 100);
        c.committed("zaijian", "再见", BASE, RIGHT, t + 200, Set.of());
        c.resetSession();
    }
    @Test public void onlyRepeatedExactCorrectionsRetractOwnTemporaryRecords() {
        CorrectionLearning c = new CorrectionLearning();
        episode(c, 1000); episode(c, 2000);
        assertEquals(0, c.retractedCount());
        episode(c, 3000);
        assertEquals(3, c.retractedCount());
        assertEquals(0, c.temporaryWeight("zaijian", "在见", 3200));
        assertTrue(c.temporaryWeight("zaijian", "再见", 3200) > 0);
        assertEquals(6, c.recordCount());
    }
    @Test public void recentRecordCountOnlyCountsRecordsInsideTheWindow() {
        CorrectionLearning c = new CorrectionLearning();
        c.committed("zaijian", "在见", BASE, WRONG, 1000, Set.of());
        assertEquals(1, c.recordCount());
        assertEquals(1, c.recentRecordCount(2000, 5000));
        assertEquals(0, c.recentRecordCount(70000, 5000));
    }
    @Test public void oneBackspaceOrDeletionAloneDoesNotRetract() {
        CorrectionLearning c = new CorrectionLearning();
        c.committed("zaijian", "在见", BASE, WRONG, 1000, Set.of());
        c.editorChanged(new CorrectionLearning.Snapshot("今天在", 0, 3), 1100);
        c.resetSession();
        assertEquals(0, c.retractedCount());
        c.editorChanged(BASE, 1200);
        assertEquals(0, c.retractedCount());
    }
    @Test public void progressiveTailDeletionAndSameWordReselectionAreNotErrors() {
        CorrectionLearning c = new CorrectionLearning();
        c.committed("zaijian", "在见", BASE, WRONG, 1000, Set.of());
        c.editorChanged(new CorrectionLearning.Snapshot("今天在", 0, 3), 1100);
        c.editorChanged(BASE, 1200);
        c.committed("zaijian", "在见", BASE, WRONG, 1300, Set.of());
        assertEquals(0, c.suspectedPairCount());
    }
    @Test public void changedQueryContextOffsetCursorOrTimeoutCannotAccuseWord() {
        for (String mode : new String[]{"query", "context", "offset", "cursor", "late", "clock"}) {
            CorrectionLearning c = new CorrectionLearning();
            for (int i=0; i<3; i++) {
                long t=1000+i*20000;
                c.committed("zaijian", "在见", BASE, WRONG, t, Set.of());
                CorrectionLearning.Snapshot b=BASE;
                if (mode.equals("context")) b=new CorrectionLearning.Snapshot("明天",0,2);
                if (mode.equals("offset")) b=new CorrectionLearning.Snapshot("今天",10,2);
                if (mode.equals("cursor")) b=new CorrectionLearning.Snapshot("今天",0,1);
                c.editorChanged(b, mode.equals("late")?t+7000:mode.equals("clock")?t-1:t+100);
                c.committed(mode.equals("query")?"zj":"zaijian", "再见", b, RIGHT, t+200, Set.of());
                c.resetSession();
            }
            assertEquals(mode,0,c.retractedCount());
        }
    }
    @Test public void fixedWordsAndInvalidInputsNeverEnterTemporaryLearning() {
        for (String word : new String[]{"123456", "hello", "", "再见！"}) {
            CorrectionLearning c=new CorrectionLearning();
            c.committed("zaijian",word,BASE,RIGHT,1000,Set.of());
            assertEquals(0,c.recordCount());
        }
        CorrectionLearning c=new CorrectionLearning();
        c.committed("zaijian","在见",BASE,WRONG,1000,Set.of("在见"));
        assertEquals(0,c.recordCount());
        c.committed("ZaiJian","在见",BASE,WRONG,1000,Set.of());
        assertEquals(0,c.recordCount());
    }
    @Test public void invalidReceiptIsRejectedAndInvalidationCancelsEvidence() {
        CorrectionLearning c=new CorrectionLearning();
        c.committed("zaijian","在见",BASE,RIGHT,1000,Set.of());
        assertEquals(0,c.recordCount());
        c.committed("zaijian","在见",BASE,WRONG,2000,Set.of());
        c.editorChanged(new CorrectionLearning.Snapshot("今天在见！",0,5),2100);
        c.editorChanged(BASE,2200);
        c.committed("zaijian","再见",BASE,RIGHT,2300,Set.of());
        assertEquals(0,c.suspectedPairCount());
    }
    @Test public void undoRebuildsLocalStatisticsWithoutForgettingOtherWords() {
        CorrectionLearning c=new CorrectionLearning();
        episode(c,1000); episode(c,2000);
        long receipt=c.checkpoint();
        episode(c,3000);
        assertEquals(3,c.retractedCount());
        assertTrue(c.rollback(receipt));
        assertEquals(0,c.retractedCount());
        assertEquals(4,c.recordCount());
        assertFalse(c.rollback(receipt+99));
        assertTrue(c.temporaryWeight("zaijian","再见",3200)>0);
    }
    @Test public void ageDecayCapsAndCollectionBoundsAreDeterministic() {
        CorrectionLearning c=new CorrectionLearning();
        for(int i=0;i<700;i++) {
            c.committed("zaijian","在见",BASE,WRONG,1000+i,Set.of());
            c.resetSession();
        }
        assertTrue(c.recordCount()<=256);
        assertTrue(c.temporaryWeight("zaijian","在见",1700)<=4);
        assertEquals(0,c.temporaryWeight("zaijian","在见",1000+8*24*60*60*1000L));
        assertEquals(0,c.temporaryWeight("zaijian","在见",1));
    }
    @Test public void repeatedEditorCallbacksCannotMultiplyEvidence() {
        CorrectionLearning c=new CorrectionLearning();
        c.committed("zaijian","在见",BASE,WRONG,1000,Set.of());
        for(int i=0;i<30;i++) c.editorChanged(BASE,1100+i);
        c.committed("zaijian","再见",BASE,RIGHT,1200,Set.of());
        c.committed("zaijian","再见",BASE,RIGHT,1200,Set.of());
        assertEquals(1,c.suspectedPairCount());
        assertEquals(0,c.retractedCount());
        assertEquals(2,c.recordCount());
    }
    @Test public void fixedProtectionAppearingBeforeCorrectionCancelsEvidence() {
        CorrectionLearning c=new CorrectionLearning();
        for(int i=0;i<3;i++) {
            c.committed("zaijian","在见",BASE,WRONG,1000+i*1000,Set.of());
            c.editorChanged(BASE,1100+i*1000);
            c.committed("zaijian","再见",BASE,RIGHT,1200+i*1000,Set.of("在见"));
            c.resetSession();
        }
        assertEquals(0,c.suspectedPairCount()); assertEquals(0,c.retractedCount());
    }
    @Test public void recentMistakesAreStillRetractedAfterRecordEviction() {
        CorrectionLearning c=new CorrectionLearning();
        for(int i=0;i<700;i++)episode(c,1000+i*1000L);
        assertEquals(256,c.recordCount());
        assertEquals(128,c.retractedCount());
    }
}
