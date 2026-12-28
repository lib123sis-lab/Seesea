/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.backup;

import java.io.*;
import java.util.*;

/** Combines staging, journal, snapshots, apply and verified rollback for personal files only.
 * Caller must validate archive/native compatibility and retain BOTH Java-write and native leases.
 * Does not apply preferences, themes, public dictionaries or clipboard database rows.
 */
public final class PersonalFileRestore {
    private PersonalFileRestore() { }
    public static final class Source {
        public final String root, path, sha256;
        public final File file;
        public Source(String root, String path, File file, String sha256) {
            this(root, path, file, sha256, false);
        }
        static Source nativeSetting(String root, String path, File file) throws IOException {
            return new Source(root, path, file, BackupRestoreIntegrityScanner.digest(file, new long[]{0L}), true);
        }
        private Source(String root, String path, File file, String sha256, boolean setting) {
            boolean allowed = setting ? (root.equals("config") && path.equals("config")) ||
                    root.equals("native-conf") || root.equals("punctuation") ||
                    (root.equals("pinyin-config") && path.equals("symbols"))
                    : root.equals("pinyin-user") || root.equals("user-dictionaries") || root.equals("english-user");
            if (!allowed)
                throw new IllegalArgumentException("只能恢复个人词库和学习文件");
            BackupRestoreJournal.validatePath(root, path);
            if (!sha256.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid payload digest");
            this.root=root; this.path=path; this.file=Objects.requireNonNull(file); this.sha256=sha256;
        }
    }
    public static final class Result {
        public final UUID transaction;
        public final int files;
        public final boolean cacheCleanupPending;
        Result(UUID transaction, int files, boolean cleanupPending) {
            this.transaction=transaction; this.files=files; this.cacheCleanupPending=cleanupPending;
        }
    }
    public static final class Failure extends IOException {
        public final boolean safeToResume;
        Failure(boolean safe, Exception cause) {
            super(safe ? "个人文件恢复未提交，原有文件已核验或回退" : "个人文件恢复需继续校验，请勿清除应用数据",cause);
            safeToResume=safe;
        }
    }
    private static void separate(File a, File b) throws IOException {
        if(a.equals(b)||a.getPath().startsWith(b.getPath()+File.separator)||b.getPath().startsWith(a.getPath()+File.separator))
            throw new IOException("恢复目录必须相互隔离");
    }
    private static void copy(Source source, File target, long[] total) throws IOException {
        File from=source.file.getAbsoluteFile();
        if(!from.equals(from.getCanonicalFile())||!from.isFile())throw new IOException("待恢复文件不可信");
        long expected=from.length();
        if(expected>512L*1024*1024||expected>1024L*1024*1024-total[0])throw new IOException("待恢复文件过大");
        long copied=0;
        try(FileInputStream in=new FileInputStream(from);FileOutputStream out=new FileOutputStream(target)) {
            byte[] buffer=new byte[65536];
            for(int n;(n=in.read(buffer))!=-1;) {
                if(n==0)continue;
                if(n>expected-copied)throw new IOException("待恢复文件读取时增大");
                out.write(buffer,0,n);copied+=n;
            }
            out.getFD().sync();
        }
        if(copied!=expected||!source.sha256.equals(BackupRestoreIntegrityScanner.digest(target,new long[]{0L}))||
                !source.sha256.equals(BackupRestoreIntegrityScanner.digest(from,new long[]{0L})))
            throw new IOException("待恢复文件摘要不匹配");
        total[0]+=copied;
    }
    private static boolean cleanup(List<File> owned) {
        boolean complete=true;
        for(int i=owned.size()-1;i>=0;i--) {
            File f=owned.get(i);
            try {
                if(!f.equals(f.getCanonicalFile())||(f.exists()&&!f.delete()))complete=false;
            } catch(IOException error){complete=false;}
        }
        return complete;
    }
    public static synchronized Result restore(List<Source> requested, File externalRoot, File privateRoot,
            File incomingRoot, BackupRestoreJournal.DirectorySync sync,
            BackupRestoreRollback.QuiescenceGate gate) throws IOException {
        Objects.requireNonNull(gate);gate.requireStopped();
        File live=BackupRestoreIntegrityScanner.trustedRoot(externalRoot);
        File saved=BackupRestoreIntegrityScanner.trustedRoot(privateRoot);
        File incoming=BackupRestoreIntegrityScanner.trustedRoot(incomingRoot);
        separate(live,saved);separate(live,incoming);separate(saved,incoming);
        // Resolve any previous transaction before creating a new one.
        BackupRestoreStartupRecovery.resolveBeforeNative(saved,live,sync,gate);
        List<Source> sources=new ArrayList<>(requested);
        if(sources.isEmpty()||sources.size()>BackupRestoreJournal.MAX_ROWS)throw new IOException("个人恢复文件数不支持");
        UUID id=UUID.randomUUID();
        File journal=new File(saved,BackupRestoreJournal.FILE_NAME);
        List<File> owned=new ArrayList<>();
        BackupRestoreJournal.Plan plan=null;
        boolean committed=false, safe=false;
        Exception failed=null;
        try {
            gate.requireStopped();
            File transaction=BackupRestoreIntegrityScanner.child(incoming,id.toString());
            if(!transaction.mkdir())throw new IOException("无法创建个人恢复暂存目录");
            owned.add(transaction);
            Set<String> keys=new HashSet<>(),roots=new HashSet<>();
            List<BackupRestoreJournal.Entry> entries=new ArrayList<>();
            long[] total={0L},oldSizes=new long[sources.size()],newSizes=new long[sources.size()];
            int index=0;
            for(Source source:sources) {
                gate.requireStopped();
                if(!keys.add(source.root+"/"+source.path))throw new IOException("重复个人恢复目标");
                File target=BackupRestoreIntegrityScanner.child(live,BackupRestoreIntegrityScanner.location(source.root)+"/"+source.path);
                if(source.root.equals("user-dictionaries")) {
                    String opposite=source.path.endsWith(".disable")?source.path.substring(0,source.path.length()-8):source.path+".disable";
                    if(keys.contains(source.root+"/"+opposite))throw new IOException("备份含同一词库的相反启停文件");
                    File conflicting=BackupRestoreIntegrityScanner.child(live,"data/pinyin/dictionaries/"+opposite);
                    if(conflicting.exists())throw new IOException("同一词库已有相反启停状态，请先在词库管理中处理冲突");
                }
                File dir=new File(transaction,source.root);
                if(roots.add(source.root)) {if(!dir.mkdir())throw new IOException("无法创建个人恢复模块目录");owned.add(dir);}
                File staged=new File(dir,source.path);owned.add(staged);
                copy(source,staged,total);
                oldSizes[index]=target.length();newSizes[index++]=staged.length();
                entries.add(new BackupRestoreJournal.Entry(source.root,source.path,
                    BackupRestoreIntegrityScanner.digest(target,new long[]{0L}),source.sha256));
            }
            BackupRestoreApply.maximumScanBytes(oldSizes,newSizes);
            long required=0;
            for(int i=0;i<oldSizes.length;i++)required+=oldSizes[i]+newSizes[i];
            if(saved.getUsableSpace()<required||live.getUsableSpace()<required)throw new IOException("空间不足，未开始修改个人文件");
            plan=BackupRestoreJournal.Plan.prepared(id,entries);
            gate.requireStopped();BackupRestoreJournal.saveAtomic(journal,plan,sync);
            BackupRestoreSnapshotCapture.capture(plan,journal,live,saved,sync,gate::requireStopped);
            BackupRestoreApply.apply(plan,journal,live,saved,incoming,sync,gate);
            committed=true;
            BackupRestoreStartupRecovery.resolveBeforeNative(saved,live,sync,gate);
            safe=true;
        } catch(Exception error) {
            failed=error;
            try {
                if(journal.exists()) {
                    BackupRestoreJournal.Plan persisted=BackupRestoreJournal.read(journal);
                    if(plan==null||!persisted.id.equals(id))throw new IOException("恢复日志归属已改变");
                    committed=persisted.stage==BackupRestoreJournal.Stage.COMMITTED;
                }
                BackupRestoreStartupRecovery.resolveBeforeNative(saved,live,sync,gate);
                safe=true;
            } catch(Exception recoveryError) {error.addSuppressed(recoveryError);}
        }
        boolean cleaned=safe&&cleanup(owned);
        if(safe&&committed)return new Result(id,sources.size(),!cleaned);
        if(failed==null)failed=new IOException("恢复未达到已提交状态");
        throw new Failure(safe,failed);
    }
}
