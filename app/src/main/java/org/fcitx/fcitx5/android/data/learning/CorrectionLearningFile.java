// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.learning;

import java.io.IOException;
import java.util.Arrays;
import org.fcitx.fcitx5.android.data.backup.PersonalRestoreWriteGate;

/** Serialized bounded private state with stale-writer/CAS checks; backend must implement atomic commit. */
public final class CorrectionLearningFile {
    /** No file IO began: a later user-driven retry may safely use the same writer. */
    public static final class RetryableGateException extends IOException {
        public RetryableGateException(IOException cause){super("Personal data restore is temporarily reserved",cause);}
    }
    public interface Backend {
        byte[] read() throws IOException; // null means no previous file; errors must never become null.
        void writeAtomic(byte[] bytes) throws IOException;
    }
    public static final class Session {
        public final CorrectionLearning model;
        private long persistedVersion;
        private volatile boolean current=true;
        private Session(CorrectionLearning model){this.model=model;}
        public synchronized boolean dirty(){return model.mutationVersion()!=persistedVersion;}
        public boolean isCurrent(){return current;}
    }
    private final Backend backend;
    private final PersonalRestoreWriteGate gate;
    private Session active;
    private byte[] expected;
    private boolean blocked;
    public CorrectionLearningFile(Backend backend,PersonalRestoreWriteGate gate){this.backend=backend;this.gate=gate;}

    public synchronized Session load(long wall,long elapsed) throws IOException {
        invalidate();
        try(PersonalRestoreWriteGate.Permit ignored=permit()) {
            byte[] bytes=backend.read();
            CorrectionLearning loaded=bytes==null?new CorrectionLearning():CorrectionLearning.fromState(bytes,wall,elapsed);
            byte[] canonical=bytes;
            if(bytes!=null && CorrectionLearning.schemaOf(bytes)<CorrectionLearning.SCHEMA_VERSION) {
                // Legacy states carry no native receipts: rewrite them once so later writes never resurrect the old shape.
                canonical=loaded.toState(wall,elapsed);
                backend.writeAtomic(canonical);
                if(!Arrays.equals(canonical,backend.read()))throw new IOException("Learning migration read-back failed");
            }
            expected=canonical==null?null:canonical.clone();
            active=new Session(loaded);blocked=false;return active;
        }
    }
    private void invalidate(){if(active!=null)active.current=false;active=null;blocked=true;}

    /** Settings reads must not revoke the keyboard's active session or drop pending edits. */
    public synchronized java.util.List<String> pinnedKeys(long wall,long elapsed) throws IOException {
        if(active!=null && !blocked) return active.model.pinnedKeys();
        try(PersonalRestoreWriteGate.Permit ignored=permit()) {
            byte[] bytes=backend.read();
            return bytes==null?java.util.Collections.emptyList():
                CorrectionLearning.fromState(bytes,wall,elapsed).pinnedKeys();
        }
    }

    public synchronized boolean unpin(String key,long wall,long elapsed) throws IOException {
        Session owner=active!=null && !blocked?active:load(wall,elapsed);
        if(!owner.model.unpin(key)) return false;
        try {
            save(owner,wall,elapsed);
            return true;
        } catch(IOException failure) {
            // The active model must not advertise an unsaved removal.
            owner.model.pin(key,elapsed);
            throw failure;
        }
    }

    /** Flush the current owner, then return an independent validated snapshot, never a live path. */
    public synchronized byte[] exportSnapshot(long wall,long elapsed) throws IOException {
        try(PersonalRestoreWriteGate.Permit ignored=permit()) {
            if(active!=null && !blocked)save(active,wall,elapsed);
            byte[] bytes=backend.read();
            if(bytes!=null)CorrectionLearning.fromState(bytes,wall,elapsed);
            return bytes==null?null:bytes.clone();
        }
    }
    /** Explicitly confirmed replacement. Atomic backend preserves old bytes until commit. */
    public synchronized void restore(byte[] payload,long wall,long elapsed) throws IOException {
        CorrectionLearning model=CorrectionLearning.fromState(payload,wall,elapsed);
        model.stripNativeBindings();
        byte[] bytes=model.toState(wall,elapsed); // Ages are rebased, expired evidence cannot revive.
        try(PersonalRestoreWriteGate.Permit ignored=permit()) {
            invalidate();
            backend.writeAtomic(bytes);
            if(!Arrays.equals(bytes,backend.read()))throw new IOException("Learning restore read-back failed");
            // No active session: the observer must explicitly reload, including after a clean restore.
            expected=bytes.clone();
        }
    }
    public synchronized boolean save(Session session,long wall,long elapsed) throws IOException {
        if(blocked || active!=session)throw new IOException("Learning state writer is no longer current");
        synchronized(session){
            if(!session.dirty())return false;
            try(PersonalRestoreWriteGate.Permit ignored=permit()) {
                if(!Arrays.equals(expected,backend.read())) {
                    blocked=true;throw new IOException("Learning state changed outside current writer");
                }
                byte[] bytes;long version;
                synchronized(session.model){version=session.model.mutationVersion();bytes=session.model.toState(wall,elapsed);}
                try {
                    backend.writeAtomic(bytes);
                    if(!Arrays.equals(bytes,backend.read()))throw new IOException("Learning state read-back failed");
                } catch(IOException failure) {
                    // Preserve unknown on-disk state; only a fresh fully validated load may resume writes.
                    blocked=true;throw failure;
                }
                expected=bytes.clone();session.persistedVersion=version;return true;
            }
        }
    }
    private PersonalRestoreWriteGate.Permit permit() throws IOException {
        try{return gate.openHandle();}catch(IOException reserved){throw new RetryableGateException(reserved);}
    }
}
