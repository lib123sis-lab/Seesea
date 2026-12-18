// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.util.Arrays;
import java.util.Objects;

/**
 * Recover a previously interrupted native-file transaction before JNI startup.
 * This class never imports archived content: it only restores the trusted old
 * bytes, or verifies an already-COMMITTED transaction. Snapshots and quarantined
 * new files are retained for independent review. No Android UI is provided.
 *
 * Caller must ensure there are no native or external writers for the whole call.
 */
public final class BackupRestoreStartupRecovery {
    private BackupRestoreStartupRecovery() { }

    private static boolean hasJournal(File root) throws IOException {
        String[] names = root.list();
        if (names == null) throw new IOException("无法读取恢复事务目录");
        for (String name : names) if (BackupRestoreJournal.FILE_NAME.equals(name)) return true;
        return false;
    }

    private static void verifySame(BackupRestoreJournal.Plan expected, File journal) throws IOException {
        final BackupRestoreJournal.Plan current;
        try { current = BackupRestoreJournal.read(journal); }
        catch (RuntimeException ex) { throw new IOException("事务记录损坏，不能解除启动阻断", ex); }
        if (!Arrays.equals(BackupRestoreJournal.encode(expected), BackupRestoreJournal.encode(current)))
            throw new IOException("事务记录在恢复过程中被改变");
    }

    private static void clearVerified(BackupRestoreJournal.Plan expected, File journal, File live,
            File privateDir, BackupRestoreJournal.DirectorySync sync,
            BackupRestoreRollback.QuiescenceGate stopped) throws IOException {
        File lock = new File(privateDir, ".backup-restore.lock");
        if (!lock.getAbsoluteFile().equals(lock.getCanonicalFile()) ||
                (lock.exists() && !lock.isFile()))
            throw new IOException("恢复事务日志锁位置不可信");
        File snapshotLock = new File(privateDir, ".backup-snapshot.lock");
        if (!snapshotLock.getAbsoluteFile().equals(snapshotLock.getCanonicalFile()) ||
                (snapshotLock.exists() && !snapshotLock.isFile()))
            throw new IOException("恢复快照锁位置不可信");
        // Lock in the same order as the snapshot writer: keep snapshots stable
        // while the final state is rehashed. Journal writers use the other lock.
        try (RandomAccessFile snapshots = new RandomAccessFile(snapshotLock, "rw");
             FileLock snapshotsHeld = snapshots.getChannel().lock();
             RandomAccessFile handle = new RandomAccessFile(lock, "rw");
             FileLock ignored = handle.getChannel().lock()) {
            stopped.requireStopped();
            verifySame(expected, journal);
            BackupRestoreIntegrityScanner.Result scanned =
                BackupRestoreIntegrityScanner.scan(expected, live, privateDir);
            BackupRestoreRecoveryPolicy.Decision decision = BackupRestoreRecoveryPolicy.decide(
                expected, scanned.current, scanned.snapshots);
            BackupRestoreRecoveryPolicy.Action required =
                expected.stage == BackupRestoreJournal.Stage.COMMITTED
                ? BackupRestoreRecoveryPolicy.Action.CLEANUP_COMMITTED
                : BackupRestoreRecoveryPolicy.Action.CLEANUP_UNCHANGED;
            if (decision.action != required)
                throw new IOException("事务目标尚未达到可清理的校验状态");
            stopped.requireStopped();
            verifySame(expected, journal);
            if (!journal.delete()) throw new IOException("恢复日志删除失败，保持引擎暂停");
            // A failure is not ignored: next startup must still independently
            // verify safety. All file bytes were validated before deletion.
            sync.sync(privateDir);
        }
    }

    /**
     * @return true only if a real, verified previous journal was reconciled;
     *         false when no transaction existed.
     * @throws IOException whenever the native engine must remain stopped.
     */
    public static synchronized boolean resolveBeforeNative(File privateRoot, File externalRoot,
            BackupRestoreJournal.DirectorySync sync,
            BackupRestoreRollback.QuiescenceGate stopped) throws IOException {
        Objects.requireNonNull(sync);
        Objects.requireNonNull(stopped);
        stopped.requireStopped();
        File privateDir = BackupRestoreIntegrityScanner.trustedRoot(privateRoot);
        // Always run the existing fail-closed gate on the ordinary path:
        // it also rejects malicious dangling journal symlinks.
        if (!hasJournal(privateDir)) {
            BackupRestoreStartupGate.requireSafeToStart(privateDir);
            return false;
        }
        File journal = new File(privateDir, BackupRestoreJournal.FILE_NAME);
        // read() rejects malformed logs, directories, and valid symlinks;
        // a dangling link is rejected rather than treated as absent.
        final BackupRestoreJournal.Plan plan;
        try { plan = BackupRestoreJournal.read(journal); }
        catch (RuntimeException ex) { throw new IOException("恢复日志异常，禁止输入引擎启动", ex); }
        File live = BackupRestoreIntegrityScanner.trustedRoot(externalRoot);
        if (live.equals(privateDir) ||
                live.getPath().startsWith(privateDir.getPath() + File.separator) ||
                privateDir.getPath().startsWith(live.getPath() + File.separator))
            throw new IOException("恢复快照与输入法数据目录未隔离");
        stopped.requireStopped();
        BackupRestoreIntegrityScanner.Result observed =
            BackupRestoreIntegrityScanner.scan(plan, live, privateDir);
        BackupRestoreRecoveryPolicy.Decision decision = BackupRestoreRecoveryPolicy.decide(
            plan, observed.current, observed.snapshots);
        if (decision.action == BackupRestoreRecoveryPolicy.Action.BLOCK_ENGINE)
            throw new IOException("恢复数据或回退点异常，禁止输入引擎启动");
        if (plan.stage == BackupRestoreJournal.Stage.COMMITTED) {
            if (decision.action != BackupRestoreRecoveryPolicy.Action.CLEANUP_COMMITTED)
                throw new IOException("已提交事务与当前磁盘数据不符");
        } else {
            if (decision.action == BackupRestoreRecoveryPolicy.Action.ROLLBACK_REQUIRED) {
                BackupRestoreRollback.recover(plan, journal, live, privateDir, sync, stopped);
            } else if (decision.action != BackupRestoreRecoveryPolicy.Action.CLEANUP_UNCHANGED) {
                throw new IOException("待恢复事务不处于安全状态");
            }
        }
        clearVerified(plan, journal, live, privateDir, sync, stopped);
        BackupRestoreStartupGate.requireSafeToStart(privateDir);
        return true;
    }
}
