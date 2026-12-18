// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Objects;

/**
 * Pre-apply, app-private rollback snapshots. No live file is ever modified.
 * NOT an Android restore entrypoint: trusted caller must stop native writers,
 * ensure sufficient space, and wire startup recovery BEFORE using this class.
 */
public final class BackupRestoreSnapshotCapture {
    private BackupRestoreSnapshotCapture() { }
    private static final long MAX_FILE = 512L * 1024 * 1024;
    private static final long MAX_TOTAL = 1024L * 1024 * 1024;

    @FunctionalInterface public interface QuiescenceGate {
        void requireStopped() throws IOException;
    }

    private static void requireSamePreparedPlan(File journal, BackupRestoreJournal.Plan plan) throws IOException {
        final BackupRestoreJournal.Plan persisted;
        try { persisted = BackupRestoreJournal.read(journal); }
        catch (RuntimeException e) { throw new IOException("恢复日志损坏，不能创建回退点", e); }
        if (plan.stage != BackupRestoreJournal.Stage.PREPARED ||
            persisted.stage != BackupRestoreJournal.Stage.PREPARED ||
            !Arrays.equals(BackupRestoreJournal.encode(persisted), BackupRestoreJournal.encode(plan)))
            throw new IOException("恢复计划已经变更或开始写入，禁止创建回退点");
    }

    private static void ensureDirectory(File trustedRoot, String relative, BackupRestoreJournal.DirectorySync sync)
            throws IOException {
        File dir = trustedRoot;
        for (String component : relative.split("/")) {
            if (component.isEmpty() || component.equals(".") || component.equals(".."))
                throw new IOException("快照路径不合法");
            File next = new File(dir, component);
            if (!next.getAbsoluteFile().equals(next.getCanonicalFile()))
                throw new IOException("快照目录含符号链接");
            if (!next.exists()) {
                if (!next.mkdir()) throw new IOException("无法创建快照目录");
                sync.sync(dir);
            }
            if (!next.isDirectory()) throw new IOException("快照目录被替换");
            dir = next;
        }
    }

    private static String copyChecked(File source, File target, long[] total) throws IOException {
        long size = source.length(), modified = source.lastModified();
        if (size < 0 || size > MAX_FILE || size > MAX_TOTAL - total[0] ||
            !source.isFile() || !source.getAbsoluteFile().equals(source.getCanonicalFile()))
            throw new IOException("原文件不可信或超过快照限额");
        final MessageDigest sha;
        try { sha = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IOException(impossible); }
        long copied = 0;
        try (FileInputStream input = new FileInputStream(source);
             FileOutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[65536];
            int n;
            while ((n = input.read(buffer)) >= 0) {
                if (n == 0) continue;
                if (n > MAX_FILE - copied || n > MAX_TOTAL - total[0])
                    throw new IOException("快照期间原文件过大");
                output.write(buffer, 0, n);
                sha.update(buffer, 0, n);
                copied += n;
                total[0] += n;
            }
            output.getFD().sync();
        }
        if (source.length() != size || source.lastModified() != modified || copied != size ||
            !source.isFile() || !source.getAbsoluteFile().equals(source.getCanonicalFile()))
            throw new IOException("快照时原文件发生变化");
        StringBuilder hex = new StringBuilder(64);
        for (byte b : sha.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return hex.toString();
    }

    /**
     * Capture exact original bytes under privateRoot/transaction UUID. Does not
     * replace an existing snapshot or change live files; retries verify copies.
     */
    public static synchronized BackupRestoreIntegrityScanner.Result capture(
            BackupRestoreJournal.Plan plan, File journal, File externalRoot, File privateRoot,
            BackupRestoreJournal.DirectorySync sync, QuiescenceGate gate) throws IOException {
        Objects.requireNonNull(plan); Objects.requireNonNull(journal);
        Objects.requireNonNull(sync); Objects.requireNonNull(gate);
        gate.requireStopped();
        requireSamePreparedPlan(journal, plan);
        File live = BackupRestoreIntegrityScanner.trustedRoot(externalRoot);
        File privateDir = BackupRestoreIntegrityScanner.trustedRoot(privateRoot);
        if (privateDir.equals(live) || privateDir.getPath().startsWith(live.getPath() + File.separator) ||
            live.getPath().startsWith(privateDir.getPath() + File.separator))
            throw new IOException("原生目录和回退目录必须隔离");
        File lock = new File(privateDir, ".backup-snapshot.lock");
        if (!lock.getCanonicalFile().equals(lock.getAbsoluteFile()) ||
            (lock.exists() && !lock.isFile())) throw new IOException("快照锁不安全");
        try (RandomAccessFile handle = new RandomAccessFile(lock, "rw");
             FileLock ignored = handle.getChannel().lock()) {
            long[] copied = {0L};
            for (BackupRestoreJournal.Entry entry : plan.entries) {
                gate.requireStopped();
                requireSamePreparedPlan(journal, plan);
                BackupRestoreJournal.validatePath(entry.root, entry.path);
                File source = BackupRestoreIntegrityScanner.child(live,
                    BackupRestoreIntegrityScanner.location(entry.root) + "/" + entry.path);
                // This verifies the original bytes, including their size and path type.
                String before = BackupRestoreIntegrityScanner.digest(source, new long[] {0L});
                if (!before.equals(entry.previousSha256))
                    throw new IOException("原文件已变化，不能建立回退快照");
                String relative = plan.id + "/" + entry.root + "/" + entry.path;
                File destination = BackupRestoreIntegrityScanner.child(privateDir, relative);
                if (entry.previousSha256.equals("-")) {
                    if (destination.exists()) throw new IOException("原文件不存在，但回退点意外存在");
                    continue;
                }
                if (destination.exists()) {
                    if (!entry.previousSha256.equals(BackupRestoreIntegrityScanner.digest(destination, new long[] {0L})))
                        throw new IOException("已有回退点与原文件不一致，拒绝覆盖");
                    continue;
                }
                String parentRelative = relative.substring(0, relative.lastIndexOf('/'));
                ensureDirectory(privateDir, parentRelative, sync);
                // Recheck after mkdirs; never follow links inserted during creation.
                destination = BackupRestoreIntegrityScanner.child(privateDir, relative);
                if (destination.exists()) throw new IOException("快照目标被并发占用");
                File parent = destination.getParentFile();
                File temporary = File.createTempFile(".backup-snapshot-", ".tmp", parent);
                try {
                    String copiedHash = copyChecked(source, temporary, copied);
                    if (!copiedHash.equals(entry.previousSha256) ||
                        !BackupRestoreIntegrityScanner.digest(source, new long[] {0L}).equals(entry.previousSha256))
                        throw new IOException("快照后原文件发生变化");
                    gate.requireStopped();
                    requireSamePreparedPlan(journal, plan);
                    if (destination.exists() || !destination.getAbsoluteFile().equals(destination.getCanonicalFile()))
                        throw new IOException("快照目标在提交前发生变化");
                    if (!temporary.renameTo(destination)) throw new IOException("无法原子提交回退快照");
                    sync.sync(parent);
                } finally {
                    if (temporary.exists() && !temporary.delete())
                        throw new IOException("临时快照清理失败");
                }
            }
            // Independent rehash before returning a usable snapshot receipt.
            BackupRestoreIntegrityScanner.Result result =
                BackupRestoreIntegrityScanner.scan(plan, live, privateDir);
            for (BackupRestoreJournal.Entry entry : plan.entries) {
                String key = entry.root + "/" + entry.path;
                if (!entry.previousSha256.equals(result.current.get(key)) ||
                    (!entry.previousSha256.equals("-") &&
                     !entry.previousSha256.equals(result.snapshots.get(key))))
                    throw new IOException("回退点终检失败，禁止恢复提交");
            }
            gate.requireStopped();
            requireSamePreparedPlan(journal, plan);
            return result;
        }
    }
}
