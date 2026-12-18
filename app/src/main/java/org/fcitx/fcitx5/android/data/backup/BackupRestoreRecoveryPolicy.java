// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Pure pre-start recovery classification. Caller supplies rehashed actual files
 * and rollback snapshots from a trusted local catalogue (never archive paths).
 * A decision does not authorize touching any file: the engine must stay stopped
 * until transactional rollback/re-hash/fsync and startup ordering exist.
 */
public final class BackupRestoreRecoveryPolicy {
    private BackupRestoreRecoveryPolicy() { }
    public enum Action { CLEANUP_UNCHANGED, ROLLBACK_REQUIRED, CLEANUP_COMMITTED, BLOCK_ENGINE }
    public static final class Decision {
        public final Action action;
        public final List<String> rollbackTargets;
        private Decision(Action action, List<String> rollbackTargets) {
            this.action = action;
            this.rollbackTargets = Collections.unmodifiableList(new ArrayList<>(rollbackTargets));
        }
    }
    private static Decision block() { return new Decision(Action.BLOCK_ENGINE, Collections.emptyList()); }
    private static boolean digest(String hash) { return "-".equals(hash) || hash != null && hash.matches("[a-f0-9]{64}"); }

    public static Decision decide(BackupRestoreJournal.Plan plan,
                                  Map<String, String> actualHashes,
                                  Map<String, String> snapshotHashes) {
        Objects.requireNonNull(plan);
        Objects.requireNonNull(actualHashes);
        Objects.requireNonNull(snapshotHashes);
        if (actualHashes.size() > BackupRestoreJournal.MAX_ROWS ||
            snapshotHashes.size() > BackupRestoreJournal.MAX_ROWS) return block();
        List<String> changed = new ArrayList<>();
        boolean fullyCommitted = true;
        for (BackupRestoreJournal.Entry entry : plan.entries) {
            String key = entry.root + "/" + entry.path;
            if (!actualHashes.containsKey(key)) return block();
            String actual = actualHashes.get(key);
            if (!digest(actual)) return block();
            if (!entry.incomingSha256.equals(actual)) fullyCommitted = false;
            if (entry.previousSha256.equals(actual)) continue;
            // Neither a known original nor a known incoming file is safe to modify.
            if (!entry.incomingSha256.equals(actual)) return block();
            // A fully committed transaction only needs an exact current hash;
            // rollback snapshots may already have been disposed of.
            if (plan.stage == BackupRestoreJournal.Stage.COMMITTED) continue;
            // Restoration of a previous non-empty file requires a previously
            // verified rollback snapshot; a known absent original needs none.
            if (!entry.previousSha256.equals("-") &&
                !entry.previousSha256.equals(snapshotHashes.get(key))) return block();
            changed.add(key);
        }
        if (plan.stage == BackupRestoreJournal.Stage.COMMITTED) {
            return fullyCommitted ? new Decision(Action.CLEANUP_COMMITTED, Collections.emptyList()) : block();
        }
        if (changed.isEmpty()) return new Decision(Action.CLEANUP_UNCHANGED, Collections.emptyList());
        return new Decision(Action.ROLLBACK_REQUIRED, changed);
    }
}
