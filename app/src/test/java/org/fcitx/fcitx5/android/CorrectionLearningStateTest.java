// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android;

import org.fcitx.fcitx5.android.data.learning.CorrectionLearning;
import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Set;
import static org.junit.Assert.*;

public class CorrectionLearningStateTest {
    private static final long WALL=2_000_000_000_000L, DAY=86_400_000L;
    private static final CorrectionLearning.Snapshot BASE=new CorrectionLearning.Snapshot("今天",0,2),
        WRONG=new CorrectionLearning.Snapshot("今天在见",0,4), RIGHT=new CorrectionLearning.Snapshot("今天再见",0,4);
    private static void episode(CorrectionLearning c,long t) {
        c.committed("zaijian","在见",BASE,WRONG,t,Set.of());c.editorChanged(BASE,t+100);
        c.committed("zaijian","再见",BASE,RIGHT,t+200,Set.of());c.resetSession();
    }
    private static CorrectionLearning learned() {
        CorrectionLearning c=new CorrectionLearning();episode(c,1000);episode(c,2000);episode(c,3000);return c;
    }
    @Test public void serializedStatePreservesRetractionsAcrossReboot() throws Exception {
        CorrectionLearning original=learned();byte[] bytes=original.toState(WALL,4000);
        CorrectionLearning loaded=CorrectionLearning.fromState(bytes,WALL+10000,100);
        assertEquals(6,loaded.recordCount());assertEquals(3,loaded.retractedCount());
        assertEquals(1,loaded.suspectedPairCount());assertEquals(0,loaded.temporaryWeight("zaijian","在见",100));
        assertTrue(loaded.temporaryWeight("zaijian","再见",100)>0);
        assertArrayEquals(bytes,original.toState(WALL,4000));
    }
    @Test public void oldEvidenceCannotReviveOrUndoLaterLearning() throws Exception {
        byte[] bytes=learned().toState(WALL,4000);
        CorrectionLearning expired=CorrectionLearning.fromState(bytes,WALL+8*DAY,5);
        assertEquals(0,expired.recordCount());assertEquals(0,expired.suspectedPairCount());
        expired.committed("zaijian","再见",BASE,RIGHT,100,Set.of());assertEquals(1,expired.recordCount());
    }
    @Test public void confidenceSurvivesRestartButPendingDeletionDoesNot() throws Exception {
        CorrectionLearning c=new CorrectionLearning();episode(c,1000);episode(c,2000);
        CorrectionLearning loaded=CorrectionLearning.fromState(c.toState(WALL,3000),WALL+1000,10000);
        episode(loaded,11000);assertEquals(3,loaded.retractedCount());
        CorrectionLearning pending=new CorrectionLearning();pending.committed("zaijian","在见",BASE,WRONG,1000,Set.of());
        pending.editorChanged(BASE,1100);
        loaded=CorrectionLearning.fromState(pending.toState(WALL,1150),WALL+50,1200);
        loaded.committed("zaijian","再见",BASE,RIGHT,1300,Set.of());assertEquals(0,loaded.suspectedPairCount());
    }
    @Test public void fullSentencesAndEditorSnapshotsAreNotSerialized() throws Exception {
        byte[] bytes=learned().toState(WALL,4000);
        assertFalse(new String(bytes,StandardCharsets.UTF_8).contains("今天"));
        assertTrue(bytes.length<CorrectionLearning.MAX_STATE_BYTES);
    }
    @Test public void tamperTruncateTrailingAndFutureVersionsAreRejected() throws Exception {
        byte[] good=learned().toState(WALL,4000);
        byte[] changed=good.clone();changed[20]^=1;reject(changed);
        for(int length:new int[]{0,1,7,31,good.length-1})reject(Arrays.copyOf(good,length));
        reject(Arrays.copyOf(good,good.length+1));reject(new byte[CorrectionLearning.MAX_STATE_BYTES+1]);
        changed=good.clone();changed[7]=99;resign(changed);reject(changed);
    }
    @Test public void wallClockRollbackAndFutureElapsedTimeFailClosed() throws Exception {
        byte[] bytes=learned().toState(WALL,4000);
        assertThrows(IOException.class,()->CorrectionLearning.fromState(bytes,WALL-1,100));
        assertThrows(IOException.class,()->learned().toState(WALL,100));
        assertThrows(IOException.class,()->CorrectionLearning.fromState(bytes,WALL,-1));
    }
    @Test public void resignedInvalidCountsIdentitiesAndReferencesAreStillRejected() throws Exception {
        byte[] good=learned().toState(WALL,4000);
        for(int field:new int[]{24,28,36,16,46,61,good.length-40}) {
            byte[] bad=good.clone();ByteBuffer edit=ByteBuffer.wrap(bad);
            switch(field) {
                case 24:edit.putInt(field,257);break;
                case 28:edit.putLong(field,0);break;
                case 36:edit.putLong(field,-1);break;
                case 16:edit.putLong(field,0);break;
                case 46:bad[field]='|';break;
                case 61:bad[field]=0;break;
                default:edit.putLong(field,999999);break;
            }
            resign(bad);reject(bad);
        }
        byte[] trailing=new byte[good.length+1];
        System.arraycopy(good,0,trailing,0,good.length-32);resign(trailing);reject(trailing);
    }
    @Test public void reloadedStatisticsStillSupportTransactionalCheckpoint() throws Exception {
        CorrectionLearning loaded=CorrectionLearning.fromState(learned().toState(WALL,4000),WALL,10000);
        long point=loaded.checkpoint();loaded.clear();assertEquals(0,loaded.recordCount());
        assertFalse(loaded.rollback(point)); // clear deliberately drops the saved private snapshot too.
        loaded=CorrectionLearning.fromState(learned().toState(WALL,4000),WALL,10000);
        point=loaded.checkpoint();episode(loaded,11000);assertTrue(loaded.rollback(point));assertEquals(6,loaded.recordCount());
    }
    @Test public void boundedStateAfterEvictionCanBeReloaded() throws Exception {
        CorrectionLearning c=new CorrectionLearning();
        for(int i=0;i<700;i++){episode(c,1000+i*1000L);}
        byte[] bytes=c.toState(WALL,800000);
        CorrectionLearning loaded=CorrectionLearning.fromState(bytes,WALL,10);
        assertEquals(c.recordCount(),loaded.recordCount());assertTrue(loaded.recordCount()<=256);
        assertEquals(c.retractedCount(),loaded.retractedCount());
    }

    @Test public void userFixedMappingSurvivesEvictionAndContraryEdits() {
        CorrectionLearning c=new CorrectionLearning();
        episode(c,1000);episode(c,2000);episode(c,3000);
        CorrectionLearning.ExistingCorrection match=c.existingCorrection(WRONG,4000,Set.of());
        assertNotNull(match);
        String key=match.ruleKey;
        assertTrue(c.pin(key,4000));
        assertEquals(1,c.pinnedCount());
        // A user who fixes a mapping on purpose must not lose it to the size limit.
        for(int i=0;i<140;i++) {
            String query="q"+i;
            learnedPair(c,query,String.valueOf((char)('一'+i)),String.valueOf((char)('一'+2000+i)),5000+i*10);
        }
        assertTrue("fixed mapping must outlive eviction",c.pinned(key));
        assertNotNull(c.existingCorrection(WRONG,9000,Set.of()));
        // Learning the opposite direction must not disarm a mapping the user fixed.
        learnedPair(c,"zaijian","再见","在见",10000);
        assertTrue(c.pinned(key));
        java.util.List<CorrectionLearning.ExistingCorrection> all=new java.util.ArrayList<>();
        CorrectionLearning.ExistingCorrection after=c.existingCorrection(WRONG,11000,Set.of());
        assertNotNull(after);
        assertEquals(key,after.ruleKey);
    }
    @Test public void pinnedKeysListsExactlyTheFixedRelations() {
        CorrectionLearning c=new CorrectionLearning();
        episode(c,1000);episode(c,2000);episode(c,3000);
        String key=c.existingCorrection(WRONG,4000,Set.of()).ruleKey;
        assertTrue(c.pinnedKeys().isEmpty());
        assertTrue(c.pin(key,5000));
        java.util.List<String> keys=c.pinnedKeys();
        assertEquals(1,keys.size());
        assertEquals(key,keys.get(0));
        assertTrue(c.unpin(key));
        assertTrue(c.pinnedKeys().isEmpty());
    }
    @Test public void fixedMappingRoundTripsThroughState() throws Exception {
        CorrectionLearning c=new CorrectionLearning();
        episode(c,1000);episode(c,2000);episode(c,3000);
        String key=c.existingCorrection(WRONG,4000,Set.of()).ruleKey;
        assertTrue(c.pin(key,4000));
        byte[] bytes=c.toState(WALL,5000);
        CorrectionLearning loaded=CorrectionLearning.fromState(bytes,WALL,6000);
        assertTrue(loaded.pinned(key));
        assertEquals(1,loaded.pinnedCount());
        assertTrue(loaded.unpin(key));
        assertFalse(loaded.pinned(key));
        CorrectionLearning after=CorrectionLearning.fromState(loaded.toState(WALL,7000),WALL,8000);
        assertFalse(after.pinned(key));
    }
    private static void reject(byte[] data) {assertThrows(IOException.class,()->CorrectionLearning.fromState(data,WALL,4000));}
    private static void resign(byte[] data) throws Exception {
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(Arrays.copyOf(data,data.length-32));
        System.arraycopy(digest,0,data,data.length-32,32);
    }

    private static void learnedPair(CorrectionLearning c,String query,String wrong,String right,long t) {
        CorrectionLearning.Snapshot before=new CorrectionLearning.Snapshot("今天",0,2);
        CorrectionLearning.Snapshot wrongAfter=new CorrectionLearning.Snapshot("今天"+wrong,0,wrong.length()+2);
        CorrectionLearning.Snapshot rightAfter=new CorrectionLearning.Snapshot("今天"+right,0,right.length()+2);
        c.committed(query,wrong,before,wrongAfter,t,Set.of());
        c.editorChanged(before,t+100);
        c.committed(query,right,before,rightAfter,t+200,Set.of());
        c.resetSession();
    }

    @Test public void serializedSectionsAreSortedSoTheSameLearningLooksIdentical() throws Exception {
        CorrectionLearning c=new CorrectionLearning();
        // Two independent phrase pairs, learned later-first so insertion order is not sorted.
        learnedPair(c,"zai","在","再",1000);
        learnedPair(c,"bu","不","部",2000);
        byte[] state=c.toState(WALL,5000);
        DataInputStream in=new DataInputStream(new ByteArrayInputStream(Arrays.copyOf(state,state.length-32)));
        in.readInt();in.readInt();in.readLong();in.readLong();
        int records=in.readInt();
        for(int i=0;i<records;i++) {
            in.readLong();in.readLong();in.readUTF();in.readUTF();in.readBoolean();
            if(in.readBoolean()) { in.readUTF();in.readLong();in.readByte(); }
        }
        int pairs=in.readInt();
        String previous=null;
        for(int i=0;i<pairs;i++) {
            String key=in.readUTF();
            if(previous!=null) assertTrue("pair keys must be sorted: "+previous+" < "+key,previous.compareTo(key)<0);
            previous=key;
            in.readLong();
            int evidence=in.readInt();
            for(int e=0;e<evidence;e++) in.readLong();
        }
        assertTrue("expected two learned pairs",pairs>=2);
    }

}
