// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup;

import java.io.File;
import java.io.IOException;
import java.util.Objects;

/**
 * Fail-closed native startup barrier for the future S4 restore transaction.
 * This component deliberately does NOT auto-delete, auto-commit, or auto-rollback.
 * Once the Android recovery coordinator is implemented it must resolve and
 * verify the journal before native startup; a COMMITTED journal is not enough.
 */
public final class BackupRestoreStartupGate {
    private BackupRestoreStartupGate() { }

    /**
     * Called before DataManager.sync() or any native dictionary enumeration.
     * The trusted app-private noBackupFilesDir is the one fixed journal location.
     * Never use archive input to supply this path.
     */
    public static void requireSafeToStart(File privateRoot) throws IOException {
        File root = Objects.requireNonNull(privateRoot).getAbsoluteFile();
        if (!root.isDirectory() || !root.equals(root.getCanonicalFile()))
            throw new IOException("恢复事务私有目录不可信，暂停输入引擎启动");
        File journal = new File(root, BackupRestoreJournal.FILE_NAME);
        if (!journal.equals(journal.getCanonicalFile()))
            throw new IOException("恢复事务日志为链接或越界路径，暂停输入引擎启动");
        // File.exists() follows links and returns false for dangling symlinks.
        // Use the owning directory entry, so a broken link is NOT treated as
        // permission to start the native engine (compatible with Android 23).
        final String[] names = root.list();
        if (names == null) throw new IOException("恢复目录无法检查，暂停输入引擎启动");
        boolean journalEntryPresent = false;
        for (String name : names) {
            if (BackupRestoreJournal.FILE_NAME.equals(name)) {
                journalEntryPresent = true;
                break;
            }
        }
        if (!journalEntryPresent) return;
        if (!journal.isFile())
            throw new IOException("恢复事务日志不是普通文件，暂停输入引擎启动");
        // Corrupt journals must not be silently treated as absent. No stage,
        // including COMMITTED, proves that filesystem hashes are still valid.
        final BackupRestoreJournal.Plan pending;
        try { pending = BackupRestoreJournal.read(journal); }
        catch (RuntimeException exception) {
            throw new IOException("恢复事务记录损坏，需要检查后再启动输入引擎", exception);
        }
        throw new IOException("检测到尚未完成核验的备份恢复事务 " + pending.stage +
                              "，已暂停输入引擎以保护个人词库");
    }
}
