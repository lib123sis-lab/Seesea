// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;

/**
 * Fail-closed rollback of an interrupted, app-private native-file transaction.
 * The caller MUST stop the native writer before entering and keep it stopped.
 * The journal and snapshots remain untouched for a separate startup cleanup step.
 * No UI/service has been wired to this component yet.
 */
public final class BackupRestoreRollback {
    private BackupRestoreRollback() { }

    @FunctionalInterface public interface QuiescenceGate {
        void requireStopped() throws IOException;
    }

    public static final class Result {
        public final int restoredFiles;
        public final int quarantinedNewFiles;
        private Result(int restoredFiles, int quarantinedNewFiles) {
            this.restoredFiles = restoredFiles;
            this.quarantinedNewFiles = quarantinedNewFiles;
        }
    }

    private static void verifyJournal(File journal, BackupRestoreJournal.Plan plan) throws IOException {
        final BackupRestoreJournal.Plan persisted;
        try { persisted = BackupRestoreJournal.read(journal); }
        catch (RuntimeException e) { throw new IOException("恢复日志损坏，禁止回滚", e); }
        if (persisted.stage == BackupRestoreJournal.Stage.COMMITTED ||
            (plan.stage != BackupRestoreJournal.Stage.PREPARED &&
             plan.stage != BackupRestoreJournal.Stage.APPLYING) ||
            !Arrays.equals(BackupRestoreJournal.encode(plan), BackupRestoreJournal.encode(persisted)))
            throw new IOException("恢复日志已变化或已提交，禁止回滚");
    }

    private static void requireQuiescent(QuiescenceGate gate, File journal,
                                         BackupRestoreJournal.Plan plan) throws IOException {
        gate.requireStopped();
        verifyJournal(journal, plan);
    }

    private static File quarantinePath(File target, BackupRestoreJournal.Plan plan) throws IOException {
        File candidate = new File(target.getParentFile(),
            ".fcitx-restore-rolled-back-" + plan.id + "-" + target.getName() + ".quarantine");
        if (!candidate.getAbsoluteFile().equals(candidate.getCanonicalFile()))
            throw new IOException("恢复隔离文件路径不可信");
        return candidate;
    }

    private static void restoreFile(File original, File snapshot, String previousHash,
                                    String incomingHash, File journal, BackupRestoreJournal.Plan plan,
                                    BackupRestoreJournal.DirectorySync sync, QuiescenceGate gate)
                                    throws IOException {
        File parent = original.getParentFile();
        if (!parent.isDirectory() || !parent.getAbsoluteFile().equals(parent.getCanonicalFile()))
            throw new IOException("原文件目录不可信");
        File temporary = File.createTempFile(".fcitx-restore-", ".tmp", parent);
        try {
            long length = snapshot.length();
            if (length < 0 || length > 512L * 1024 * 1024)
                throw new IOException("回退副本超出大小限制");
            try (FileInputStream input = new FileInputStream(snapshot);
                 FileOutputStream output = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[65536];
                long copied = 0;
                int n;
                while ((n = input.read(buffer)) != -1) {
                    if (n == 0) continue;
                    if (n > length - copied) throw new IOException("回退副本复制中改变");
                    output.write(buffer, 0, n);
                    copied += n;
                }
                if (copied != length) throw new IOException("回退副本复制中缩短");
                output.getFD().sync();
            }
            if (!previousHash.equals(BackupRestoreIntegrityScanner.digest(temporary, new long[] {0L})) ||
                !previousHash.equals(BackupRestoreIntegrityScanner.digest(snapshot, new long[] {0L})))
                throw new IOException("回退副本重新校验失败");
            requireQuiescent(gate, journal, plan);
            if (!incomingHash.equals(BackupRestoreIntegrityScanner.digest(original, new long[] {0L})))
                throw new IOException("原文件发生并发变化，禁止覆盖");
            // Same-directory rename on Android app-private POSIX storage. Never
            // delete the old file before this point or use copy-overwrite.
            BackupRestoreJournal.replaceAtomic(temporary, original);
            sync.sync(parent);
            if (!previousHash.equals(BackupRestoreIntegrityScanner.digest(original, new long[] {0L})))
                throw new IOException("回退完成后摘要不匹配");
        } finally {
            if (temporary.exists() && !temporary.delete())
                throw new IOException("临时回退文件清理失败");
        }
    }

    /**
     * Returns only when all selected native files equal their original hashes.
     * On any error, retain journal/snapshots; partial rollback is retried safely.
     * Newly created files are renamed to deterministic hidden quarantine files
     * in the same parent instead of being deleted.
     */
    public static synchronized Result recover(BackupRestoreJournal.Plan plan, File journal,
               File externalRoot, File privateSnapshotRoot,
               BackupRestoreJournal.DirectorySync sync, QuiescenceGate gate) throws IOException {
        Objects.requireNonNull(plan); Objects.requireNonNull(journal);
        Objects.requireNonNull(sync); Objects.requireNonNull(gate);
        requireQuiescent(gate, journal, plan);
        File live = BackupRestoreIntegrityScanner.trustedRoot(externalRoot);
        File privateRoot = BackupRestoreIntegrityScanner.trustedRoot(privateSnapshotRoot);
        if (privateRoot.equals(live) ||
            privateRoot.getPath().startsWith(live.getPath() + File.separator) ||
            live.getPath().startsWith(privateRoot.getPath() + File.separator))
            throw new IOException("恢复目录与原生目录未隔离");
        File lockPath = new File(privateRoot, ".backup-snapshot.lock");
        if (!lockPath.getAbsoluteFile().equals(lockPath.getCanonicalFile()) ||
            (lockPath.exists() && !lockPath.isFile()))
            throw new IOException("回退互斥锁位置不可信");
        try (RandomAccessFile handle = new RandomAccessFile(lockPath, "rw");
             FileLock ignored = handle.getChannel().lock()) {
            requireQuiescent(gate, journal, plan);
            BackupRestoreIntegrityScanner.Result observed =
                BackupRestoreIntegrityScanner.scan(plan, live, privateRoot);
            BackupRestoreRecoveryPolicy.Decision decision =
                BackupRestoreRecoveryPolicy.decide(plan, observed.current, observed.snapshots);
            if (decision.action == BackupRestoreRecoveryPolicy.Action.BLOCK_ENGINE ||
                decision.action == BackupRestoreRecoveryPolicy.Action.CLEANUP_COMMITTED)
                throw new IOException("当前数据状态不可安全回滚");
            int restored = 0, quarantined = 0;
            for (int i = plan.entries.size() - 1; i >= 0; i--) {
                BackupRestoreJournal.Entry entry = plan.entries.get(i);
                requireQuiescent(gate, journal, plan);
                // Rescan the full state between steps; a changed, unknown hash
                // must not be erased even if an earlier file was rolled back.
                observed = BackupRestoreIntegrityScanner.scan(plan, live, privateRoot);
                decision = BackupRestoreRecoveryPolicy.decide(plan, observed.current, observed.snapshots);
                if (decision.action == BackupRestoreRecoveryPolicy.Action.BLOCK_ENGINE ||
                    decision.action == BackupRestoreRecoveryPolicy.Action.CLEANUP_COMMITTED)
                    throw new IOException("回退期间文件发生不可预期变化");
                String key = entry.root + "/" + entry.path;
                String actual = observed.current.get(key);
                if (entry.previousSha256.equals(actual)) continue;
                if (!entry.incomingSha256.equals(actual)) throw new IOException("当前文件摘要未知");
                File target = BackupRestoreIntegrityScanner.child(live,
                    BackupRestoreIntegrityScanner.location(entry.root) + "/" + entry.path);
                if (entry.previousSha256.equals("-")) {
                    File quarantine = quarantinePath(target, plan);
                    if (quarantine.exists()) throw new IOException("隔离位置已有文件，禁止覆盖");
                    requireQuiescent(gate, journal, plan);
                    if (!actual.equals(BackupRestoreIntegrityScanner.digest(target, new long[] {0L})))
                        throw new IOException("新文件已变化，禁止移动");
                    if (!target.renameTo(quarantine)) throw new IOException("新文件隔离重命名失败");
                    sync.sync(target.getParentFile());
                    quarantined++;
                } else {
                    File snapshot = BackupRestoreIntegrityScanner.child(privateRoot,
                        plan.id + "/" + entry.root + "/" + entry.path);
                    if (!entry.previousSha256.equals(observed.snapshots.get(key)))
                        throw new IOException("缺少验证通过的旧文件快照");
                    restoreFile(target, snapshot, entry.previousSha256, actual,
                                journal, plan, sync, gate);
                    restored++;
                }
            }
            requireQuiescent(gate, journal, plan);
            observed = BackupRestoreIntegrityScanner.scan(plan, live, privateRoot);
            decision = BackupRestoreRecoveryPolicy.decide(plan, observed.current, observed.snapshots);
            if (decision.action != BackupRestoreRecoveryPolicy.Action.CLEANUP_UNCHANGED)
                throw new IOException("回退后仍有未恢复文件，禁止重启引擎");
            return new Result(restored, quarantined);
        }
    }
}
