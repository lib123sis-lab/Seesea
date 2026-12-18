// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.util.Arrays;
import java.util.Objects;

/**
 * Applies already validated native/config/theme files from an isolated staging root.
 * NOT an archive importer or Android UI entrypoint. A trusted caller must keep ALL
 * writers stopped, validate binary compatibility, and arrange startup recovery.
 * Typed preferences deliberately remain outside this file-level transaction.
 * On failure, retain journal/snapshots for BackupRestoreStartupRecovery; never
 * attempt to hide partial writes or erase a concurrently changed destination.
 */
public final class BackupRestoreApply {
    private BackupRestoreApply() { }

    /** Upper bound for every intermediate live + rollback scan, not free disk space. */
    public static long maximumScanBytes(long[] previousBytes, long[] incomingBytes) throws IOException {
        if (previousBytes.length == 0 || previousBytes.length != incomingBytes.length ||
            previousBytes.length > BackupRestoreJournal.MAX_ROWS)
            throw new IOException("恢复大小清单不合法");
        long total = 0, maxFile = 512L * 1024 * 1024, maxTotal = 1024L * 1024 * 1024;
        for (int i = 0; i < previousBytes.length; i++) {
            long oldSize = previousBytes[i], newSize = incomingBytes[i];
            if (oldSize < 0 || oldSize > maxFile || newSize < 0 || newSize > maxFile)
                throw new IOException("恢复文件大小超限");
            long worst = Math.max(oldSize, newSize) + oldSize;
            if (worst > maxTotal - total) throw new IOException("恢复及回退扫描总量超过安全限额");
            total += worst;
        }
        return total;
    }

    private static void separate(File first, File second) throws IOException {
        if (first.equals(second) || first.getPath().startsWith(second.getPath() + File.separator) ||
            second.getPath().startsWith(first.getPath() + File.separator))
            throw new IOException("恢复来源、目标与回退根目录必须互相隔离");
    }

    private static void verifyPlan(File journal, BackupRestoreJournal.Plan expected,
            BackupRestoreRollback.QuiescenceGate gate) throws IOException {
        gate.requireStopped();
        final BackupRestoreJournal.Plan actual;
        try { actual = BackupRestoreJournal.read(journal); }
        catch (RuntimeException e) { throw new IOException("恢复事务日志无效，禁止写入", e); }
        if (!Arrays.equals(BackupRestoreJournal.encode(actual), BackupRestoreJournal.encode(expected)))
            throw new IOException("恢复事务已被改变，禁止继续写入");
    }

    private static File source(File staging, BackupRestoreJournal.Plan plan,
            BackupRestoreJournal.Entry entry) throws IOException {
        return BackupRestoreIntegrityScanner.child(staging, plan.id + "/" + entry.root + "/" + entry.path);
    }

    private static File destination(File live, BackupRestoreJournal.Entry entry) throws IOException {
        return BackupRestoreIntegrityScanner.child(live,
            BackupRestoreIntegrityScanner.location(entry.root) + "/" + entry.path);
    }

    private static void requireOriginals(BackupRestoreJournal.Plan plan, File live, File saved) throws IOException {
        BackupRestoreIntegrityScanner.Result scan = BackupRestoreIntegrityScanner.scan(plan, live, saved);
        for (BackupRestoreJournal.Entry entry : plan.entries) {
            String key = entry.root + "/" + entry.path;
            if (!entry.previousSha256.equals(scan.current.get(key)) ||
                (!entry.previousSha256.equals("-") && !entry.previousSha256.equals(scan.snapshots.get(key))))
                throw new IOException("原文件或回退快照不匹配，禁止开始恢复");
        }
    }

    private static void requireRecoverable(BackupRestoreJournal.Plan plan, File live, File saved) throws IOException {
        BackupRestoreIntegrityScanner.Result scan = BackupRestoreIntegrityScanner.scan(plan, live, saved);
        // Recovery may safely skip an untouched target without a snapshot. Apply
        // cannot: the NEXT write would destroy the only remaining original bytes.
        for (BackupRestoreJournal.Entry entry : plan.entries)
            if (!entry.previousSha256.equals("-") &&
                !entry.previousSha256.equals(scan.snapshots.get(entry.root + "/" + entry.path)))
                throw new IOException("后续写入缺少完整旧快照，禁止覆盖原文件");
        BackupRestoreRecoveryPolicy.Action action = BackupRestoreRecoveryPolicy.decide(plan,
            scan.current, scan.snapshots).action;
        if (action != BackupRestoreRecoveryPolicy.Action.CLEANUP_UNCHANGED &&
            action != BackupRestoreRecoveryPolicy.Action.ROLLBACK_REQUIRED)
            throw new IOException("恢复目标或回退快照发生未知变化，停止后续写入");
    }

    private static void ensureParent(File live, File parent, BackupRestoreJournal.DirectorySync sync)
            throws IOException {
        if (parent.equals(live)) return;
        ensureParent(live, parent.getParentFile(), sync);
        // Check existing and dangling entries before mkdir, then independently afterwards.
        String relative = parent.getPath().substring(live.getPath().length() + 1).replace(File.separatorChar, '/');
        BackupRestoreIntegrityScanner.child(live, relative);
        if (!parent.exists()) {
            if (!parent.mkdir()) throw new IOException("无法创建恢复目标目录");
            sync.sync(parent.getParentFile());
        }
        if (!parent.isDirectory()) throw new IOException("恢复目标父级不是目录");
        BackupRestoreIntegrityScanner.child(live, relative);
    }

    private static void replace(BackupRestoreJournal.Plan plan, BackupRestoreJournal.Entry entry,
            File journal, File live, File saved, File staging, BackupRestoreJournal.DirectorySync sync,
            BackupRestoreRollback.QuiescenceGate gate) throws IOException {
        File target = destination(live, entry);
        ensureParent(live, target.getParentFile(), sync);
        verifyPlan(journal, plan, gate);
        File from = source(staging, plan, entry);
        if (!entry.incomingSha256.equals(BackupRestoreIntegrityScanner.digest(from, new long[] {0L})))
            throw new IOException("待恢复内容已经改变");
        File temporary = File.createTempFile(".fcitx-restore-incoming-", ".tmp", target.getParentFile());
        try {
            long expected = from.length(), copied = 0;
            try (FileInputStream in = new FileInputStream(from);
                 FileOutputStream out = new FileOutputStream(temporary)) {
                byte[] bytes = new byte[65536];
                for (int n; (n = in.read(bytes)) != -1; ) {
                    if (n == 0) continue;
                    gate.requireStopped();
                    if (n > expected - copied) throw new IOException("待恢复内容复制时增大");
                    out.write(bytes, 0, n); copied += n;
                }
                if (copied != expected) throw new IOException("待恢复内容复制不完整");
                out.getFD().sync();
            }
            if (!entry.incomingSha256.equals(BackupRestoreIntegrityScanner.digest(temporary, new long[] {0L})) ||
                !entry.incomingSha256.equals(BackupRestoreIntegrityScanner.digest(source(staging, plan, entry), new long[] {0L})))
                throw new IOException("待恢复内容提交前摘要校验失败");
            verifyPlan(journal, plan, gate);
            // Copying and hashing can take time; a pre-copy receipt cannot
            // authorize destruction of old bytes after its snapshot disappears.
            requireRecoverable(plan, live, saved);
            target = destination(live, entry);
            if (!entry.previousSha256.equals(BackupRestoreIntegrityScanner.digest(target, new long[] {0L})))
                throw new IOException("目标文件被并发修改，禁止覆盖");
            BackupRestoreJournal.replaceAtomic(temporary, target);
            sync.sync(target.getParentFile());
            if (!entry.incomingSha256.equals(BackupRestoreIntegrityScanner.digest(destination(live, entry), new long[] {0L})))
                throw new IOException("恢复写入后摘要不匹配");
        } finally {
            if (temporary.exists() && !temporary.delete()) throw new IOException("恢复临时文件清理失败");
        }
    }

    /**
     * PREPARED + complete old snapshots -> APPLYING -> verified COMMITTED.
     * Staging layout: staging/transaction UUID/allowlisted root/relative path.
     * Never resumes APPLYING: startup recovery must first reconcile that journal.
     * Returns a durable COMMITTED plan, but leaves cleanup to startup recovery.
     */
    public static synchronized BackupRestoreJournal.Plan apply(BackupRestoreJournal.Plan prepared,
            File journal, File externalRoot, File privateSnapshotRoot, File stagingRoot,
            BackupRestoreJournal.DirectorySync sync, BackupRestoreRollback.QuiescenceGate gate) throws IOException {
        Objects.requireNonNull(prepared); Objects.requireNonNull(journal);
        Objects.requireNonNull(sync); Objects.requireNonNull(gate);
        if (prepared.stage != BackupRestoreJournal.Stage.PREPARED)
            throw new IOException("只能提交尚未开始写入的恢复事务");
        verifyPlan(journal, prepared, gate);
        File live = BackupRestoreIntegrityScanner.trustedRoot(externalRoot);
        File saved = BackupRestoreIntegrityScanner.trustedRoot(privateSnapshotRoot);
        File incoming = BackupRestoreIntegrityScanner.trustedRoot(stagingRoot);
        separate(live, saved); separate(live, incoming); separate(saved, incoming);
        if (!journal.getAbsoluteFile().equals(new File(saved, BackupRestoreJournal.FILE_NAME)))
            throw new IOException("恢复日志必须位于可信回退根目录");
        File lock = BackupRestoreIntegrityScanner.child(saved, ".backup-snapshot.lock");
        if (lock.exists() && !lock.isFile()) throw new IOException("恢复互斥锁不可信");
        try (RandomAccessFile handle = new RandomAccessFile(lock, "rw");
             FileLock ignored = handle.getChannel().lock()) {
            verifyPlan(journal, prepared, gate);
            requireOriginals(prepared, live, saved);
            long[] total = {0L};
            long[] oldSizes = new long[prepared.entries.size()], newSizes = new long[prepared.entries.size()];
            int index = 0;
            for (BackupRestoreJournal.Entry entry : prepared.entries) {
                verifyPlan(journal, prepared, gate);
                if (!entry.incomingSha256.equals(BackupRestoreIntegrityScanner.digest(source(incoming, prepared, entry), total)))
                    throw new IOException("待恢复文件缺失或摘要不匹配");
                oldSizes[index] = destination(live, entry).length();
                newSizes[index++] = source(incoming, prepared, entry).length();
            }
            maximumScanBytes(oldSizes, newSizes);
            // No live write or stage transition until EVERY payload and snapshot passed.
            verifyPlan(journal, prepared, gate);
            requireOriginals(prepared, live, saved);
            BackupRestoreJournal.Plan applying = prepared.next(BackupRestoreJournal.Stage.APPLYING);
            BackupRestoreJournal.saveAtomic(journal, applying, sync);
            for (BackupRestoreJournal.Entry entry : applying.entries) {
                verifyPlan(journal, applying, gate);
                requireRecoverable(applying, live, saved);
                replace(applying, entry, journal, live, saved, incoming, sync, gate);
            }
            verifyPlan(journal, applying, gate);
            requireRecoverable(applying, live, saved);
            BackupRestoreIntegrityScanner.Result finalState = BackupRestoreIntegrityScanner.scan(applying, live, saved);
            for (BackupRestoreJournal.Entry entry : applying.entries)
                if (!entry.incomingSha256.equals(finalState.current.get(entry.root + "/" + entry.path)))
                    throw new IOException("恢复最终文件校验失败，保留事务等待回退");
            verifyPlan(journal, applying, gate);
            BackupRestoreJournal.Plan committed = applying.next(BackupRestoreJournal.Stage.COMMITTED);
            BackupRestoreJournal.saveAtomic(journal, committed, sync);
            verifyPlan(journal, committed, gate);
            return committed;
        }
    }
}
