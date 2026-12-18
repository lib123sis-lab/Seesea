// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android;

import org.fcitx.fcitx5.android.data.learning.CorrectionLearning;
import org.fcitx.fcitx5.android.data.learning.CorrectionLearningFile;
import org.fcitx.fcitx5.android.data.learning.FixedPhraseRevision;

import java.io.IOException;
import java.util.Set;
import org.fcitx.fcitx5.android.input.learning.*;
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate;
import org.junit.Test;
import static org.junit.Assert.*;

public class CorrectionLearningFileTest {
    @Test public void settingsUnpinKeepsWriterAndOtherContexts() throws Exception {
        Memory disk=new Memory();
        CorrectionLearningFile file=new CorrectionLearningFile(disk,new PersonalRestoreWriteGate());
        CorrectionLearningFile.Session live=file.load(WALL,1000);
        String key="zaijian|再建|再见|"+"a".repeat(64);
        String other="zaijian|再建|再见|"+"b".repeat(64);
        assertTrue(live.model.pin(key,1000));
        assertTrue(live.model.pin(other,1000));
        assertEquals(2,file.pinnedKeys(WALL,1100).size());
        assertEquals(0,disk.writes);
        assertTrue(file.unpin(key,WALL,1200));
        assertFalse(file.unpin(key,WALL,1200));
        assertTrue(live.isCurrent());
        assertEquals(java.util.List.of(other),file.pinnedKeys(WALL,1300));
        assertEquals(java.util.List.of(other),CorrectionLearning.fromState(disk.bytes,WALL,1300).pinnedKeys());
        disk.fail=true;
        assertThrows(IOException.class,()->file.unpin(other,WALL,1400));
        assertTrue(live.model.pinned(other));
        assertEquals(java.util.List.of(other),file.pinnedKeys(WALL,1500));
    }
    @Test public void backupFlushesDirtyStateWithoutRevokingWriter() throws Exception {
        Memory disk=new Memory();CorrectionLearningFile file=new CorrectionLearningFile(disk,new PersonalRestoreWriteGate());
        assertNull(file.exportSnapshot(WALL,1000));
        CorrectionLearningFile.Session current=file.load(WALL,1000);learn(current,1000);
        byte[] exported=file.exportSnapshot(WALL,1100);
        assertEquals(1,CorrectionLearning.fromState(exported,WALL,1100).recordCount());
        assertFalse(current.dirty());assertTrue(current.isCurrent());
        exported[0]^=1;assertNotEquals(exported[0],disk.bytes[0]);
        learn(current,1200);assertTrue(file.save(current,WALL,1300));
    }
    @Test public void restoreRevokesEvenCleanWriterAndRejectsBadPayloadBeforeWrite() throws Exception {
        Memory disk=new Memory();CorrectionLearningFile file=new CorrectionLearningFile(disk,new PersonalRestoreWriteGate());
        CorrectionLearningFile.Session old=file.load(WALL,1000);learn(old,1000);file.save(old,WALL,1100);
        byte[] before=disk.bytes.clone();
        assertThrows(IOException.class,()->file.restore(new byte[]{1,2},WALL,1200));
        assertTrue(old.isCurrent());assertArrayEquals(before,disk.bytes);
        CorrectionLearning empty=new CorrectionLearning();file.restore(empty.toState(WALL,1200),WALL,1200);
        assertFalse(old.isCurrent());assertThrows(IOException.class,()->file.save(old,WALL,1300));
        assertEquals(0,file.load(WALL,1400).model.recordCount());
    }
    @Test public void restoreAndExportRespectGateAndUncertainCommitRevokesWriter() throws Exception {
        Memory disk=new Memory();PersonalRestoreWriteGate gate=new PersonalRestoreWriteGate();
        CorrectionLearningFile file=new CorrectionLearningFile(disk,gate);CorrectionLearningFile.Session old=file.load(WALL,1000);
        learn(old,1000);PersonalRestoreWriteGate.Pending pending=gate.reserveRestore();
        byte[] payload=new CorrectionLearning().toState(WALL,1000);
        assertThrows(CorrectionLearningFile.RetryableGateException.class,()->file.restore(payload,WALL,1100));
        assertThrows(CorrectionLearningFile.RetryableGateException.class,()->file.exportSnapshot(WALL,1100));
        assertTrue(old.isCurrent());assertEquals(0,disk.writes);pending.cancelBeforeApply();
        disk.fail=true;assertThrows(IOException.class,()->file.restore(payload,WALL,1200));
        assertFalse(old.isCurrent());assertThrows(IOException.class,()->file.save(old,WALL,1300));
    }
    private static final long WALL=2_000_000_000_000L;
    private static class Memory implements CorrectionLearningFile.Backend {
        byte[] bytes;int writes;boolean fail,corrupt;
        public byte[] read(){return bytes==null?null:bytes.clone();}
        public void writeAtomic(byte[] next) throws IOException {
            writes++;if(fail)throw new IOException("synthetic write failure");
            bytes=next.clone();if(corrupt)bytes[0]^=1;
        }
    }
    private static void learn(CorrectionLearningFile.Session s,long now) {
        s.model.committed("zaijian","再见",new CorrectionLearning.Snapshot("今天",0,2),
            new CorrectionLearning.Snapshot("今天再见",0,4),now,Set.of());s.model.resetSession();
    }
    @Test public void writesOnlyDirtyValidatedStateAndReloads() throws Exception {
        Memory disk=new Memory();CorrectionLearningFile file=new CorrectionLearningFile(disk,new PersonalRestoreWriteGate());
        CorrectionLearningFile.Session session=file.load(WALL,1000);
        assertFalse(file.save(session,WALL,1000));assertEquals(0,disk.writes);
        learn(session,1000);assertTrue(session.dirty());assertTrue(file.save(session,WALL,1100));assertFalse(session.dirty());
        assertFalse(file.save(session,WALL,1200));assertEquals(1,disk.writes);
        CorrectionLearningFile.Session loaded=file.load(WALL+1000,10);assertEquals(1,loaded.model.recordCount());assertFalse(loaded.dirty());
    }
    @Test public void staleObserverCannotOverwriteNewSession() throws Exception {
        Memory disk=new Memory();CorrectionLearningFile file=new CorrectionLearningFile(disk,new PersonalRestoreWriteGate());
        CorrectionLearningFile.Session old=file.load(WALL,1000);learn(old,1000);
        CorrectionLearningFile.Session current=file.load(WALL,1100);learn(current,1100);
        assertThrows(IOException.class,()->file.save(old,WALL,1200));assertEquals(0,disk.writes);
        assertTrue(file.save(current,WALL,1300));
    }
    @Test public void externalChangeAndBadFileAreNeverSilentlyOverwritten() throws Exception {
        Memory disk=new Memory();CorrectionLearningFile file=new CorrectionLearningFile(disk,new PersonalRestoreWriteGate());
        CorrectionLearningFile.Session session=file.load(WALL,1000);learn(session,1000);file.save(session,WALL,1100);
        disk.bytes[0]^=1;byte[] bad=disk.bytes.clone();learn(session,1200);
        assertThrows(IOException.class,()->file.save(session,WALL,1300));assertArrayEquals(bad,disk.bytes);
        assertThrows(IOException.class,()->file.load(WALL,1400));assertEquals(1,disk.writes);
    }
    @Test public void failedCommitPreservesPreviousStateAndBlocksBlindRetries() throws Exception {
        Memory disk=new Memory();CorrectionLearningFile file=new CorrectionLearningFile(disk,new PersonalRestoreWriteGate());
        CorrectionLearningFile.Session session=file.load(WALL,1000);learn(session,1000);file.save(session,WALL,1100);
        byte[] previous=disk.bytes.clone();disk.fail=true;learn(session,1200);
        assertThrows(IOException.class,()->file.save(session,WALL,1300));assertArrayEquals(previous,disk.bytes);
        disk.fail=false;assertThrows(IOException.class,()->file.save(session,WALL,1400));assertEquals(2,disk.writes);
        CorrectionLearningFile.Session reload=file.load(WALL+1000,1500);assertEquals(1,reload.model.recordCount());
    }
    @Test public void readbackMismatchBlocksWriterAndRestoreGatePreventsWrite() throws Exception {
        Memory disk=new Memory();PersonalRestoreWriteGate gate=new PersonalRestoreWriteGate();
        CorrectionLearningFile file=new CorrectionLearningFile(disk,gate);
        CorrectionLearningFile.Session session=file.load(WALL,1000);learn(session,1000);
        PersonalRestoreWriteGate.Pending pending=gate.reserveRestore();
        assertThrows(IOException.class,()->file.save(session,WALL,1100));assertEquals(0,disk.writes);
        pending.cancelBeforeApply();disk.corrupt=true;
        assertThrows(IOException.class,()->file.save(session,WALL,1200));
        assertThrows(IOException.class,()->file.save(session,WALL,1300));assertEquals(1,disk.writes);
    }
    @Test public void fixedRevisionRejectsReadersDuringNestedChanges() {
        FixedPhraseRevision revision=new FixedPhraseRevision();long before=revision.readableRevision();
        FixedPhraseRevision.Change outer=revision.beginChange(),inner=revision.beginChange();
        assertEquals(-1,revision.readableRevision());inner.close();assertEquals(-1,revision.readableRevision());
        outer.close();assertTrue(revision.readableRevision()>before);long after=revision.readableRevision();
        outer.close();assertEquals(after,revision.readableRevision());
    }
}
