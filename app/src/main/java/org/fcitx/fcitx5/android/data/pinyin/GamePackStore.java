// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/** Operates only on namespaced optional packs, never on personal learning dictionaries. */
public final class GamePackStore {
    public interface DirectorySync { void sync(File directory) throws IOException; }
    public static final class RecoveryException extends IOException {
        public final boolean safeForNative;
        RecoveryException(boolean safe){super(safe?"可选词库恢复失败，文件已隔离并保留，请检查词库管理":"可选词库恢复失败且无法隔离，暂不能安全启动输入引擎");safeForNative=safe;}
    }
    public static final class Definition {
        public final String id, sha256;
        public final long bytes;
        public Definition(String id,String sha256,long bytes) { this(id,sha256,bytes,4L*1024*1024); }
        public static Definition downloaded(String id,String sha256,long bytes) { return new Definition(id,sha256,bytes,64L*1024*1024); }
        private Definition(String id,String sha256,long bytes,long limit) {
            if(!id.matches("[a-z0-9][a-z0-9-]{0,63}") || !sha256.matches("[a-f0-9]{64}") || bytes<=0 || bytes>limit)
                throw new IllegalArgumentException("Invalid game pack manifest");
            this.id=id;this.sha256=sha256;this.bytes=bytes;
        }
    }
    public static final class State {
        public final boolean installed, enabled, current;
        State(boolean installed,boolean enabled,boolean current){this.installed=installed;this.enabled=enabled;this.current=current;}
    }
    private static final ConcurrentHashMap<String,Object> LOCKS=new ConcurrentHashMap<>();
    private final Object lock;
    private final DirectorySync directorySync;
    private final File directory;
    private final String prefix;
    private final long limit;
    public GamePackStore(File directory) throws IOException { this(directory,d->{}); }
    public GamePackStore(File directory,DirectorySync sync) throws IOException { this(directory,"optional-game-",4L*1024*1024,sync); }
    public static GamePackStore downloaded(File directory) throws IOException { return downloaded(directory,d->{}); }
    public static GamePackStore downloaded(File directory,DirectorySync sync) throws IOException { return new GamePackStore(directory,"optional-download-",64L*1024*1024,sync); }
    private GamePackStore(File directory,String prefix,long limit,DirectorySync sync) throws IOException {
        this.directory=directory; this.prefix=prefix; this.limit=limit; this.directorySync=java.util.Objects.requireNonNull(sync);
        this.lock=LOCKS.computeIfAbsent(directory.getCanonicalPath()+"/"+prefix,key->new Object());
        if(!directory.isDirectory() && !directory.mkdirs()) throw new IOException("词库目录不可用");
    }
    private File active(Definition p){return new File(directory,prefix+p.id+".dict");}
    private File disabled(Definition p){return new File(directory,prefix+p.id+".dict.disable");}
    private File receipt(Definition p){return new File(directory,prefix+p.id+".sha256");}
    private File journal(Definition p){return new File(directory,prefix+p.id+".transaction");}
    /** Called on the engine thread before native dictionary loading; normal starts hash no dictionaries. */
    public int recoverPendingTransactions() throws IOException {
        synchronized(lock) {
            File[] pending=directory.listFiles((dir,name)->name.startsWith(prefix)&&name.endsWith(".transaction"));
            if(pending==null)throw new RecoveryException(false);
            int count=0;RecoveryException failure=null;boolean safeForNative=true;
            for(File file:pending) {
                String id=file.getName().substring(prefix.length(),file.getName().length()-".transaction".length());
                if(!id.matches("[a-z0-9][a-z0-9-]{0,63}"))continue;
                try {
                    if(!file.isFile()||file.length()>8192)throw new IOException("安装恢复记录不可读取");
                    Properties data=new Properties();try(InputStream in=new FileInputStream(file)){data.load(in);}
                    String sha=data.getProperty("newHash","");
                    if(!sha.matches("[a-f0-9]{64}"))throw new IOException("安装恢复校验记录不合法");
                    recoverTransaction(new Definition(id,sha,1,limit));count++;
                } catch(IOException|IllegalArgumentException e) {
                    if(failure==null)failure=new RecoveryException(true);failure.addSuppressed(e);
                    File active=new File(directory,prefix+id+".dict");
                    if(active.exists()) {
                        try {
                            if(!active.isFile())throw new IOException("可选词库路径不是文件，未移动文件夹");
                            File blocked=File.createTempFile(prefix+id+"-recovery-",".dict.disable",directory);
                            if(!blocked.delete()||!active.renameTo(blocked))throw new IOException("无法隔离未完成安装的词库");
                            directorySync.sync(directory);
                        } catch(IOException quarantineFailure){safeForNative=false;failure.addSuppressed(quarantineFailure);}
                    }
                }
            }
            if(failure!=null){if(!safeForNative){RecoveryException unsafe=new RecoveryException(false);unsafe.addSuppressed(failure);throw unsafe;}throw failure;}
            return count;
        }
    }
    private File backupFile(String name,String expectedPrefix) throws IOException {
        if(!name.matches(expectedPrefix+"[a-zA-Z0-9-]+\\.tmp"))throw new IOException("安装恢复记录中的文件名不合法");
        return new File(directory,name);
    }
    /** A durable journal rolls an interrupted multi-file swap back before exposing its state. */
    private void recoverTransaction(Definition p) throws IOException {
        File journal=journal(p);if(!journal.exists())return;
        if(!journal.isFile()||journal.length()>8192)throw new IOException("安装恢复记录不可读取");
        Properties data=new Properties();try(InputStream in=new FileInputStream(journal)){data.load(in);}
        String oldName=data.getProperty("old",""),destName=data.getProperty("destination",""),
            oldHash=data.getProperty("oldHash",""),newHash=data.getProperty("newHash",""),receiptHash=data.getProperty("receiptHash","");
        if(!destName.equals(active(p).getName())&&!destName.equals(disabled(p).getName()))throw new IOException("安装恢复目标不合法");
        if(!oldName.isEmpty()&&!oldName.equals(active(p).getName())&&!oldName.equals(disabled(p).getName()))throw new IOException("安装恢复来源不合法");
        if(!newHash.matches("[a-f0-9]{64}")||(!oldName.isEmpty()&&!oldHash.matches("[a-f0-9]{64}"))||(!receiptHash.isEmpty()&&!receiptHash.matches("[a-f0-9]{64}")))throw new IOException("安装恢复校验记录不合法");
        File old=oldName.isEmpty()?null:new File(directory,oldName),destination=new File(directory,destName),marker=receipt(p);
        File backup=old==null?null:backupFile(data.getProperty("backup",""),"optional-backup-");
        File receiptBackup=receiptHash.isEmpty()?null:backupFile(data.getProperty("receiptBackup",""),"optional-receipt-backup-");
        boolean moved=backup!=null&&backup.exists(),receiptMoved=receiptBackup!=null&&receiptBackup.exists();
        // Validate all surviving files before deleting or renaming anything.
        if(moved&&!hash(backup).equals(oldHash))throw new IOException("原词库备份校验失败，未修改文件");
        if(old!=null&&!moved&&(!old.isFile()||!hash(old).equals(oldHash)))throw new IOException("原词库未找到，保留恢复记录");
        if(moved&&old.exists()&&!old.equals(destination))throw new IOException("发现重复原词库，未修改文件");
        if(destination.exists()&&!(old!=null&&!moved&&old.equals(destination))&&!hash(destination).equals(newHash))throw new IOException("恢复目标内容未知，未修改文件");
        if(receiptMoved&&!hash(receiptBackup).equals(receiptHash))throw new IOException("原安装记录备份校验失败");
        String newReceiptHash=hashText(newHash+"\n");
        if(marker.exists()) {String h=hash(marker);if(!h.equals(receiptHash)&&!h.equals(newReceiptHash))throw new IOException("安装记录内容未知，未修改文件");}
        if(!receiptHash.isEmpty()&&!receiptMoved&&(!marker.isFile()||!hash(marker).equals(receiptHash)))throw new IOException("原安装记录未找到");
        if(destination.exists()&&(moved||old==null||!old.equals(destination))&&!destination.delete())throw new IOException("无法回滚新词库");
        if(moved&&!backup.renameTo(old))throw new IOException("无法恢复旧词库，备份已保留");
        if(receiptMoved){if(marker.exists()&&!marker.delete())throw new IOException("无法回滚安装记录");if(!receiptBackup.renameTo(marker))throw new IOException("无法恢复安装记录，备份已保留");}
        else if(receiptHash.isEmpty()&&marker.exists()&&!marker.delete())throw new IOException("无法清理未完成的安装记录");
        directorySync.sync(directory);
        if(!journal.delete())throw new IOException("无法完成安装恢复");
        directorySync.sync(directory);
    }
    private static String hashText(String value) throws IOException {
        try {MessageDigest digest=MessageDigest.getInstance("SHA-256");StringBuilder hex=new StringBuilder();for(byte b:digest.digest(value.getBytes(StandardCharsets.US_ASCII)))hex.append(String.format("%02x",b&255));return hex.toString();}
        catch(NoSuchAlgorithmException e){throw new IOException(e);}
    }
    private File installed(Definition p) throws IOException {
        if(p.bytes>limit)throw new IOException("词库超过该资源类别的大小限制");
        recoverTransaction(p);
        File on=active(p),off=disabled(p);
        if(on.exists() && off.exists())throw new IOException("发现重复词库文件，未修改任何文件");
        File file=on.exists()?on:off.exists()?off:null;
        if(file!=null){
            String actual=hash(file), registered="";
            File receipt=receipt(p);
            if(receipt.isFile() && receipt.length()<=80) {
                try(InputStream in=new FileInputStream(receipt)){
                    byte[] b=new byte[(int)receipt.length()]; int at=0,n;
                    while(at<b.length && (n=in.read(b,at,b.length-at))>0)at+=n;
                    registered=new String(b,StandardCharsets.US_ASCII).trim();
                }
            }
            if(!actual.equals(p.sha256) && !actual.equals(registered))
                throw new IOException("词库内容与安装记录不符，拒绝覆盖或删除");
        }
        return file;
    }
    public State state(Definition p) throws IOException {
        synchronized(lock) {
        File file=installed(p);
        return file==null?new State(false,false,false):new State(true,file.equals(active(p)),hash(file).equals(p.sha256));
            }
    }
    /** Verified bytes for a bounded, known-version update rollback; never exports personal files. */
    byte[] readCurrent(Definition p) throws IOException {
        synchronized(lock) {
            File file=installed(p);
            if(file==null || file.length()!=p.bytes || !hash(file).equals(p.sha256))
                throw new IOException("已安装词库不是已知版本，未覆盖原文件");
            ByteArrayOutputStream output=new ByteArrayOutputStream((int)p.bytes);
            try(InputStream input=new FileInputStream(file)) {
                byte[] buffer=new byte[8192];int count;
                while((count=input.read(buffer))!=-1) {
                    if(output.size()+count>p.bytes)throw new IOException("词库在读取时发生变化");
                    output.write(buffer,0,count);
                }
            }
            if(output.size()!=p.bytes)throw new IOException("词库在读取时发生变化");
            return output.toByteArray();
        }
    }
    public synchronized void install(Definition p,InputStream input,boolean enable) throws IOException {
        install(p,input,enable,()->{});
    }
    /** The callback checks cancellation between chunks; the final swap is non-cancellable. */
    public void install(Definition p,InputStream input,boolean enable,Runnable checkCancelled) throws IOException {
        synchronized(lock) {
        File temp=null, receiptTemp=null, backup=null, receiptBackup=null;
        File existing=null, destination=enable?active(p):disabled(p), marker=receipt(p);
        boolean committed=false, oldMoved=false, receiptMoved=false;
        try(InputStream in=input) {
            checkCancelled.run(); existing=installed(p);
            if(marker.exists()&&!marker.isFile())throw new IOException("安装记录路径不可用，原词库已保留");
            if(directory.getUsableSpace()<p.bytes+4096)throw new IOException("存储空间不足");
            temp=File.createTempFile("optional-pack-",".tmp",directory);
            long total=0;
            try(FileOutputStream out=new FileOutputStream(temp)) {
                byte[] b=new byte[65536]; int n;
                while((n=in.read(b))!=-1){checkCancelled.run();if(n==0)continue;total+=n;if(total>p.bytes)throw new IOException("词库大小校验失败");out.write(b,0,n);}
                out.getFD().sync();
            }
            checkCancelled.run();
            if(total!=p.bytes||!hash(temp).equals(p.sha256))throw new IOException("词库完整性校验失败");
            receiptTemp=File.createTempFile("optional-receipt-",".tmp",directory);
            try(FileOutputStream out=new FileOutputStream(receiptTemp)){out.write((p.sha256+"\n").getBytes(StandardCharsets.US_ASCII));out.getFD().sync();}
            checkCancelled.run();
            if(existing!=null){backup=File.createTempFile("optional-backup-",".tmp",directory);if(!backup.delete())throw new IOException("无法准备旧词库备份");}
            if(marker.exists()){receiptBackup=File.createTempFile("optional-receipt-backup-",".tmp",directory);if(!receiptBackup.delete())throw new IOException("无法准备安装记录备份");}
            Properties recovery=new Properties();recovery.setProperty("old",existing==null?"":existing.getName());recovery.setProperty("destination",destination.getName());
            recovery.setProperty("oldHash",existing==null?"":hash(existing));recovery.setProperty("newHash",p.sha256);
            recovery.setProperty("backup",backup==null?"":backup.getName());recovery.setProperty("receiptBackup",receiptBackup==null?"":receiptBackup.getName());
            recovery.setProperty("receiptHash",marker.exists()?hash(marker):"");
            File journalTemp=File.createTempFile("optional-transaction-",".tmp",directory);
            try {try(FileOutputStream out=new FileOutputStream(journalTemp)){recovery.store(out,"Optional dictionary transaction");out.getFD().sync();}
                if(!journalTemp.renameTo(journal(p)))throw new IOException("无法保存安装恢复记录");
            } finally {journalTemp.delete();}
            directorySync.sync(directory);
            checkCancelled.run();
            if(existing!=null){if(!existing.renameTo(backup))throw new IOException("无法备份旧词库");oldMoved=true;}
            if(marker.exists()){if(!marker.renameTo(receiptBackup))throw new IOException("无法备份安装记录");receiptMoved=true;}
            if(!temp.renameTo(destination))throw new IOException("无法安装词库");
            if(!receiptTemp.renameTo(marker))throw new IOException("无法保存安装记录");
            directorySync.sync(directory);
            if(!journal(p).delete())throw new IOException("无法确认安装事务");
            directorySync.sync(directory);
            committed=true;
        } finally {
            if(!committed) {
                recoverTransaction(p);
            } else {
                if(backup!=null)backup.delete(); if(receiptBackup!=null)receiptBackup.delete();
                directorySync.sync(directory);
            }
            if(temp!=null)temp.delete(); if(receiptTemp!=null)receiptTemp.delete();
            if(backup!=null&&!oldMoved)backup.delete();if(receiptBackup!=null&&!receiptMoved)receiptBackup.delete();
        }
            }
    }
    public void setEnabled(Definition p,boolean enable) throws IOException {
        synchronized(lock) {
        File file=installed(p);
        if(file==null)throw new IOException("词库尚未安装");
        File target=enable?active(p):disabled(p);
        if(!file.equals(target) && !file.renameTo(target))throw new IOException("词库状态保存失败");
        directorySync.sync(directory);
            }
    }
    public void remove(Definition p) throws IOException {
        synchronized(lock) {
        File file=installed(p);
        if(file!=null && !file.delete())throw new IOException("无法删除游戏词库副本");
        File r=receipt(p);if(r.exists() && !r.delete())throw new IOException("无法删除词库安装记录");
        directorySync.sync(directory);
            }
    }
    private static String hash(File file) throws IOException {
        try {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream in=new FileInputStream(file)){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)digest.update(b,0,n);}
            StringBuilder hex=new StringBuilder();for(byte b:digest.digest())hex.append(String.format("%02x",b&255));
            return hex.toString();
        } catch(NoSuchAlgorithmException e){throw new IOException(e);}
    }
}
