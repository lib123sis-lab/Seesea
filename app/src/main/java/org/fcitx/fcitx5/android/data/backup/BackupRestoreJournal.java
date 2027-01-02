// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.backup;

import java.io.IOException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * A bounded, persistent *plan*, not permission to apply a restore. The runtime
 * must separately stop native writers, recheck old/new file hashes, make rollback
 * snapshots, fsync directories, and recover BEFORE native files are consumed.
 *
 * No archive-controlled absolute file names ever enter this journal.
 */
public final class BackupRestoreJournal {
    public static final String FILE_NAME = "backup-restore.transaction";
    public static final int MAX_ROWS = 1024;
    public static final int MAX_BYTES = 256 * 1024;
    private static final String MAGIC = "S4J1";
    private static final String HASH = "[a-f0-9]{64}";

    private BackupRestoreJournal() { }

    public enum Stage { PREPARED, APPLYING, COMMITTED }

    @FunctionalInterface public interface DirectorySync {
        void sync(File directory) throws IOException;
    }

    public static final class Entry {
        public final String root;
        public final String path;
        public final String previousSha256;
        public final String incomingSha256;

        public Entry(String root, String path, String previousSha256, String incomingSha256) {
            validatePath(root, path);
            if (!(previousSha256.equals("-") || previousSha256.matches(HASH)) ||
                    !incomingSha256.matches(HASH)) throw new IllegalArgumentException("备份事务摘要不合法");
            this.root = root;
            this.path = path;
            this.previousSha256 = previousSha256;
            this.incomingSha256 = incomingSha256;
        }
    }

    public static final class Plan {
        public final UUID id;
        public final Stage stage;
        public final List<Entry> entries;

        private Plan(UUID id, Stage stage, List<Entry> entries) {
            this.id = Objects.requireNonNull(id);
            this.stage = Objects.requireNonNull(stage);
            Objects.requireNonNull(entries);
            if (entries.isEmpty() || entries.size() > MAX_ROWS) throw new IllegalArgumentException("备份事务目标数不合法");
            List<Entry> copy = new ArrayList<>(entries);
            Set<String> targets = new HashSet<>();
            for (Entry e : copy) {
                Objects.requireNonNull(e);
                if (!targets.add(e.root + "/" + e.path)) throw new IllegalArgumentException("备份事务目标重复");
            }
            this.entries = Collections.unmodifiableList(copy);
        }

        /** New transactions must start in PREPARED; callers cannot mint a committed journal. */
        public static Plan prepared(UUID id, List<Entry> entries) {
            return new Plan(id, Stage.PREPARED, entries);
        }

        public Plan next(Stage newStage) {
            if (!(stage == Stage.PREPARED && newStage == Stage.APPLYING ||
                  stage == Stage.APPLYING && newStage == Stage.COMMITTED))
                throw new IllegalStateException("非法的恢复事务状态迁移");
            return new Plan(id, newStage, entries);
        }
    }

    private static boolean hasControlCharacter(String path) {
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c < 32 || c == 127) return true;
        }
        return false;
    }

    /** Do not allow arbitrary folders, optional packs, traversal or sync/credential paths. */
    public static void validatePath(String root, String path) {
        Objects.requireNonNull(root);
        Objects.requireNonNull(path);
        if (path.isEmpty() || path.getBytes(StandardCharsets.UTF_8).length > 512 ||
            path.startsWith("/") || path.contains("\\") || path.contains(":") ||
            hasControlCharacter(path) ||
            path.contains("//") || path.equals(".") || path.equals("..") ||
            path.startsWith("../") || path.endsWith("/..") || path.contains("/../") ||
            path.startsWith("./") || path.endsWith("/.") || path.contains("/./"))
            throw new IllegalArgumentException("备份事务路径不安全");
        boolean allowed;
        switch (root) {
            case "pinyin-user": allowed = path.equals("user.dict") || path.equals("user.history") || path.equals("customphrase"); break;
            case "english-user": allowed = path.equals("hidden-words.txt"); break;
            case "pinyin-config": allowed = path.equals("sp.dat") || path.equals("symbols"); break;
            case "config": allowed = path.equals("config") || path.equals("profile") || path.equals("conf/pinyin.conf"); break;
            case "native-conf": allowed = path.equals("pinyin.conf") || path.equals("punctuation.conf") ||
                path.equals("chttrans.conf") || path.equals("table.conf"); break;
            case "punctuation": allowed = path.equals("punc.mb.zh_CN") || path.equals("punc.mb.zh_TW") ||
                path.equals("punc.mb.zh_HK"); break;
            case "preferences": allowed = path.equals("values.json"); break;
            case "user-dictionaries":
                allowed = path.indexOf('/') < 0 && path.length() <= 160 &&
                    (path.endsWith(".dict") || path.endsWith(".dict.disable")) &&
                    !path.startsWith("optional-game-") && !path.startsWith("optional-download-") &&
                    !path.startsWith(".");
                break;
            case "themes":
                allowed = path.indexOf('/') < 0 && path.length() <= 160 && !path.startsWith(".") &&
                    (path.endsWith(".json") || path.endsWith("-src") || path.endsWith("-cropped.png"));
                break;
            default: allowed = false;
        }
        if (!allowed) throw new IllegalArgumentException("备份事务目标不属于可恢复的白名单");
    }

    public static byte[] encode(Plan plan) {
        StringBuilder out = new StringBuilder();
        out.append(MAGIC).append('\t').append(plan.id).append('\t').append(plan.stage)
           .append('\t').append(plan.entries.size()).append('\n');
        for (Entry e : plan.entries) {
            String escaped = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(e.path.getBytes(StandardCharsets.UTF_8));
            out.append(e.root).append('\t').append(escaped).append('\t')
               .append(e.previousSha256).append('\t').append(e.incomingSha256).append('\n');
        }
        byte[] bytes = out.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IllegalArgumentException("备份事务日志过大");
        return bytes;
    }

    public static Plan decode(byte[] bytes) {
        Objects.requireNonNull(bytes);
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw new IllegalArgumentException("备份事务日志大小不合法");
        final String data;
        try {
            data = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) { throw new IllegalArgumentException("备份事务日志编码不合法", e); }
        if (!data.endsWith("\n")) throw new IllegalArgumentException("备份事务日志不完整");
        String[] lines = data.split("\n", -1);
        if (lines.length < 3 || lines.length > MAX_ROWS + 2 || !lines[lines.length - 1].isEmpty())
            throw new IllegalArgumentException("备份事务日志行数不合法");
        String[] header = lines[0].split("\t", -1);
        if (header.length != 4 || !header[0].equals(MAGIC) ||
            !header[1].matches("[a-f0-9-]{36}") || !header[3].matches("[1-9][0-9]{0,3}"))
            throw new IllegalArgumentException("备份事务头不合法");
        try {
            UUID id = UUID.fromString(header[1]);
            if (!id.toString().equals(header[1])) throw new IllegalArgumentException("事务标识不规范");
            Stage stage = Stage.valueOf(header[2]);
            int count = Integer.parseInt(header[3]);
            if (count != lines.length - 2 || count > MAX_ROWS) throw new IllegalArgumentException("备份事务行数不匹配");
            List<Entry> entries = new ArrayList<>();
            for (int i = 1; i <= count; i++) {
                String[] parts = lines[i].split("\t", -1);
                if (parts.length != 4 || !parts[1].matches("[A-Za-z0-9_-]{1,700}"))
                    throw new IllegalArgumentException("备份事务目标格式不合法");
                byte[] raw = Base64.getUrlDecoder().decode(parts[1]);
                if (!Base64.getUrlEncoder().withoutPadding().encodeToString(raw).equals(parts[1]))
                    throw new IllegalArgumentException("备份事务路径编码不规范");
                String path = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
                entries.add(new Entry(parts[0], path, parts[2], parts[3]));
            }
            return new Plan(id, stage, entries);
        } catch (Exception e) {
            throw new IllegalArgumentException("备份事务日志损坏或不受支持", e);
        }
    }

    /** Only advance an existing journal; a new restore must not destroy pending recovery. */
    private static void verifyTransition(File destination, Plan incoming) throws IOException {
        if (!destination.exists()) {
            if (incoming.stage != Stage.PREPARED)
                throw new IOException("首次写入事务必须从 PREPARED 开始");
            return;
        }
        // Parsing errors are fatal; never overwrite an unreadable older journal.
        final Plan previous;
        try { previous = read(destination); }
        catch (RuntimeException e) { throw new IOException("已有备份事务损坏，禁止覆盖", e); }
        if (!previous.id.equals(incoming.id) || previous.entries.size() != incoming.entries.size())
            throw new IOException("已有不同恢复事务，禁止覆盖");
        for (int i = 0; i < previous.entries.size(); i++) {
            Entry a = previous.entries.get(i), b = incoming.entries.get(i);
            if (!a.root.equals(b.root) || !a.path.equals(b.path) ||
                !a.previousSha256.equals(b.previousSha256) ||
                !a.incomingSha256.equals(b.incomingSha256))
                throw new IOException("恢复事务目标或摘要不可改变");
        }
        if (previous.stage == incoming.stage) return; // exact idempotent write
        if (!(previous.stage == Stage.PREPARED && incoming.stage == Stage.APPLYING ||
              previous.stage == Stage.APPLYING && incoming.stage == Stage.COMMITTED))
            throw new IOException("恢复事务不能回退、跳级或覆盖已完成记录");
    }

    /**
     * Serialize writers across threads and processes with a stable private lock file.
     * Keep the lock inode: deleting it after unlock could split concurrent lock domains.
     * All paths are local app-private paths supplied by trusted code, never archive input.
     */
    public static synchronized void saveAtomic(File target, Plan plan, DirectorySync sync) throws IOException {
        Objects.requireNonNull(target); Objects.requireNonNull(plan); Objects.requireNonNull(sync);
        if (!FILE_NAME.equals(target.getName())) throw new IllegalArgumentException("事务日志文件名不合法");
        File destination = target.getAbsoluteFile();
        File parent = destination.getParentFile();
        if (parent == null || !parent.isDirectory() ||
            !parent.getCanonicalFile().equals(parent) ||
            !destination.getCanonicalFile().equals(destination) ||
            (destination.exists() && !destination.isFile()))
            throw new IOException("事务日志位置不安全");
        File lockPath = new File(parent, ".backup-restore.lock");
        if (!lockPath.getCanonicalFile().equals(lockPath) ||
            (lockPath.exists() && !lockPath.isFile()))
            throw new IOException("事务锁位置不安全");
        try (RandomAccessFile lockHandle = new RandomAccessFile(lockPath, "rw");
             FileLock ignored = lockHandle.getChannel().lock()) {
            verifyTransition(destination, plan);
            byte[] encoded = encode(plan);
            File staging = File.createTempFile(".backup-restore-", ".tmp", parent);
            try {
                try (FileOutputStream out = new FileOutputStream(staging)) {
                    out.write(encoded);
                    out.getFD().sync();
                }
                replaceAtomic(staging, destination);
                sync.sync(parent);
            } finally {
                if (staging.exists() && !staging.delete()) throw new IOException("事务临时文件清理失败");
            }
        }
    }

    /** Android/POSIX rename replaces an existing file; Windows File.renameTo does not.
     * Keep java.nio.file references reflective on the Windows-only host path: these
     * APIs are absent on Android API23-25. Never delete the old journal as a fallback.
     */
    static void replaceAtomic(File source, File destination) throws IOException {
        if (!System.getProperty("os.name", "").startsWith("Windows")) {
            if (!source.renameTo(destination)) throw new IOException("原子替换事务日志失败");
            return;
        }
        try {
            Class<?> path = Class.forName("java.nio.file.Path");
            Class<?> option = Class.forName("java.nio.file.CopyOption");
            Class<?> standard = Class.forName("java.nio.file.StandardCopyOption");
            Object options = java.lang.reflect.Array.newInstance(option, 2);
            java.lang.reflect.Array.set(options, 0, standard.getField("ATOMIC_MOVE").get(null));
            java.lang.reflect.Array.set(options, 1, standard.getField("REPLACE_EXISTING").get(null));
            java.lang.reflect.Method toPath = File.class.getMethod("toPath");
            Class.forName("java.nio.file.Files").getMethod("move", path, path, options.getClass())
                .invoke(null, toPath.invoke(source), toPath.invoke(destination), options);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            throw new IOException("原子替换事务日志失败", cause);
        } catch (ReflectiveOperationException e) {
            throw new IOException("当前主机不支持安全原子替换事务日志", e);
        }
    }

    public static Plan read(File path) throws IOException {
        File target = Objects.requireNonNull(path).getAbsoluteFile();
        if (!FILE_NAME.equals(target.getName()) ||
            !target.getCanonicalFile().equals(target) || !target.isFile())
            throw new IOException("事务日志不是可信的普通文件");
        if (target.length() < 1 || target.length() > MAX_BYTES) throw new IOException("事务日志超出大小限制");
        try (FileInputStream in = new FileInputStream(target);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            while (true) {
                int n = in.read(buffer);
                if (n == -1) break;
                if (n == 0) continue;
                if (n > MAX_BYTES - out.size()) throw new IOException("事务日志读取超过允许大小");
                out.write(buffer, 0, n);
            }
            try { return decode(out.toByteArray()); } catch (RuntimeException e) { throw new IOException("事务日志损坏或不受支持", e); }
        }
    }
}
