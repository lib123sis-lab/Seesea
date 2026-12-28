// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Rehashes trusted app-owned native paths and transaction-specific rollback copies.
 * Read-only: no native engine stop, no deletion, no restore, no snapshot creation.
 * Caller MUST have quiesced native writers and supplied a trusted private snapshot root.
 */
public final class BackupRestoreIntegrityScanner {
    private BackupRestoreIntegrityScanner() { }
    private static final long MAX_FILE_BYTES = 512L * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 1024L * 1024 * 1024;

    public static final class Result {
        public final Map<String, String> current;
        public final Map<String, String> snapshots;
        private Result(Map<String, String> current, Map<String, String> snapshots) {
            this.current = Collections.unmodifiableMap(new LinkedHashMap<>(current));
            this.snapshots = Collections.unmodifiableMap(new LinkedHashMap<>(snapshots));
        }
    }

    static File trustedRoot(File root) throws IOException {
        File absolute = Objects.requireNonNull(root).getAbsoluteFile();
        if (!absolute.isDirectory() || !absolute.equals(absolute.getCanonicalFile()))
            throw new IOException("恢复根目录不是可信普通目录");
        return absolute;
    }

    static String location(String root) throws IOException {
        switch (root) {
            case "pinyin-user":
            case "pinyin-config": return "data/pinyin";
            case "english-user": return "data/english";
            case "user-dictionaries": return "data/pinyin/dictionaries";
            case "config": return "config";
            case "native-conf": return "config/conf";
            case "punctuation": return "data/punctuation";
            case "themes": return "theme";
            // Typed preference restore requires a separate SharedPreferences adapter.
            default: throw new IOException("该恢复模块必须使用专用适配器，禁止文件级恢复");
        }
    }

    static File child(File root, String relative) throws IOException {
        File f = new File(root, relative);
        // Reject linked parents, linked leaves and paths that escape trusted root.
        File current = f;
        while (!current.equals(root)) {
            if (!current.getAbsoluteFile().equals(current.getCanonicalFile()))
                throw new IOException("恢复来源包含链接或越界路径");
            // getCanonicalFile() cannot reliably resolve a symlink whose target
            // does not exist; its directory entry still exists in the parent.
            rejectDanglingEntry(current);
            current = current.getParentFile();
            if (current == null) throw new IOException("恢复来源越界");
        }
        return f;
    }

    private static void rejectDanglingEntry(File file) throws IOException {
        if (file.exists()) return;
        File parent = file.getParentFile();
        if (parent != null && parent.isDirectory()) {
            String[] names = parent.list();
            if (names == null) throw new IOException("无法检查恢复目录条目");
            for (String name : names) {
                if (name.equals(file.getName()))
                    throw new IOException("恢复路径含悬空链接或异常目录项");
            }
        }
    }

    static String digest(File file, long[] counter) throws IOException {
        if (!file.exists()) {
            rejectDanglingEntry(file);
            return "-";
        }
        if (!file.isFile() || !file.getAbsoluteFile().equals(file.getCanonicalFile()))
            throw new IOException("恢复来源不是可信普通文件");
        long originalLength = file.length(), originalModified = file.lastModified();
        if (originalLength < 0 || originalLength > MAX_FILE_BYTES ||
            originalLength > MAX_TOTAL_BYTES - counter[0])
            throw new IOException("恢复文件超出核验限额");
        final MessageDigest hash;
        try { hash = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IOException(impossible); }
        long bytes = 0;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) >= 0; ) {
                if (n == 0) continue;
                if (n > MAX_FILE_BYTES - bytes || n > MAX_TOTAL_BYTES - counter[0])
                    throw new IOException("恢复核验期间文件增大或超限");
                hash.update(buf, 0, n);
                bytes += n;
                counter[0] += n;
            }
        }
        if (bytes != originalLength || file.length() != originalLength ||
            file.lastModified() != originalModified || !file.isFile() ||
            !file.getAbsoluteFile().equals(file.getCanonicalFile()))
            throw new IOException("恢复核验时来源发生变化");
        StringBuilder out = new StringBuilder(64);
        for (byte b : hash.digest()) out.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }

    /** Never returns archive-supplied absolute paths. Missing files are represented by '-'. */
    public static Result scan(BackupRestoreJournal.Plan plan, File externalRoot,
                              File privateSnapshotRoot) throws IOException {
        Objects.requireNonNull(plan);
        File live = trustedRoot(externalRoot);
        File snapshot = trustedRoot(privateSnapshotRoot);
        if (snapshot.equals(live) || snapshot.getPath().startsWith(live.getPath() + File.separator) ||
            live.getPath().startsWith(snapshot.getPath() + File.separator))
            throw new IOException("备份回退目录与原生数据目录必须隔离");
        File transaction = child(snapshot, plan.id.toString());
        Map<String, String> current = new LinkedHashMap<>(), copies = new LinkedHashMap<>();
        long[] used = {0L};
        for (BackupRestoreJournal.Entry item : plan.entries) {
            BackupRestoreJournal.validatePath(item.root, item.path);
            String key = item.root + "/" + item.path;
            String observed = digest(child(live, location(item.root) + "/" + item.path), used);
            if (current.put(key, observed) != null) throw new IOException("重复恢复目标");
            File rollback = child(snapshot, plan.id + "/" + item.root + "/" + item.path);
            String observedCopy = digest(rollback, used);
            if (!observedCopy.equals("-")) {
                // A rollback snapshot must match the journal's original bytes.
                if (!observedCopy.equals(item.previousSha256))
                    throw new IOException("恢复回退快照摘要不符");
                copies.put(key, observedCopy);
            }
        }
        return new Result(current, copies);
    }
}
