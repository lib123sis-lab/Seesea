// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin;

import java.io.*;
import java.security.*;

/** Known public imports only. Edited imports are never removed by a bulk operation. */
public final class PublicDictionaryFiles {
    private PublicDictionaryFiles() {}
    public static File installed(File directory,String id) throws IOException {
        if(!id.matches("[a-z][a-z0-9-]{0,63}"))throw new IOException("Invalid public dictionary id");
        File on=new File(directory,id+".dict"),off=new File(directory,id+".dict.disable");
        if(on.exists()&&off.exists())throw new IOException("发现同名启用与停用副本，请先检查词库");
        File file=on.exists()?on:off.exists()?off:null;
        if(file!=null&&!file.isFile())throw new IOException("词库路径不是文件");
        return file;
    }
    public static void disable(File directory,String id) throws IOException {
        File file=installed(directory,id);
        if(file!=null&&file.getName().endsWith(".dict")&&!file.renameTo(new File(directory,id+".dict.disable")))
            throw new IOException("无法停用词库，原文件保留");
    }
    /** Caller authenticates the native file and holds the shared dictionary writer lock. */
    public static void installDisabled(File directory,String id,File source) throws IOException {
        if(installed(directory,id)!=null)throw new IOException("同名词库已存在，原文件保留");
        File staged=File.createTempFile("public-install-",".tmp",directory);
        try {
            try(InputStream input=new FileInputStream(source);FileOutputStream output=new FileOutputStream(staged)) {
                byte[] buffer=new byte[32768];int count;
                while((count=input.read(buffer))!=-1)output.write(buffer,0,count);
                output.getFD().sync();
            }
            if(installed(directory,id)!=null||!staged.renameTo(new File(directory,id+".dict.disable")))
                throw new IOException("无法安装词库，原文件保留");
        } finally {if(staged.exists())staged.delete();}
    }
    /** Android caller supplies Os.rename; tests substitute the same atomic replace boundary. */
    public interface Replace { void move(File from,File to) throws IOException; }
    private static boolean contains(String[] hashes,String value) {
        for(String hash:hashes)if(hash.equals(value))return true;
        return false;
    }
    public static boolean needsInstall(File directory,String id,String currentHash,String[] previousHashes) throws IOException {
        File file=installed(directory,id);
        if(file==null)return true;
        String actual=hash(file);
        return !actual.equals(currentHash)&&contains(previousHashes,actual);
    }
    /** Shared writer lock required. Known versions only; preserve enabled state and edited imports. */
    public static boolean installOrUpdate(File directory,String id,File source,String currentHash,String[] previousHashes,Replace replace) throws IOException {
        File before=installed(directory,id);
        if(before==null){installDisabled(directory,id,source);return true;}
        String oldHash=hash(before);
        if(oldHash.equals(currentHash)||!contains(previousHashes,oldHash))return false;
        File staged=File.createTempFile("public-install-",".tmp",directory);
        try {
            try(InputStream input=new FileInputStream(source);FileOutputStream output=new FileOutputStream(staged)) {
                byte[] buffer=new byte[32768];int count;
                while((count=input.read(buffer))!=-1)output.write(buffer,0,count);
                output.getFD().sync();
            }
            if(!hash(staged).equals(currentHash))throw new IOException("新版词库完整性校验失败，原文件保留");
            File now=installed(directory,id);
            if(!before.equals(now)||!hash(now).equals(oldHash))throw new IOException("词库已变化，未覆盖原文件");
            replace.move(staged,before);
            return true;
        } finally {if(staged.exists())staged.delete();}
    }
    public static void removeUnmodified(File directory,String id,String expectedHash) throws IOException {
        removeKnown(directory,id,new String[]{expectedHash});
    }
    public static void removeKnown(File directory,String id,String[] knownHashes) throws IOException {
        File file=installed(directory,id);
        if(file==null)return;
        if(!contains(knownHashes,hash(file)))throw new IOException("词库已编辑或版本不同，批量卸载已跳过；可在词库页单独处理");
        if(!file.delete())throw new IOException("无法卸载词库");
    }
    public static String hash(File file) throws IOException {
        try {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream input=new FileInputStream(file)){
                byte[] buffer=new byte[32768];int read;
                while((read=input.read(buffer))!=-1)digest.update(buffer,0,read);
            }
            StringBuilder value=new StringBuilder();for(byte b:digest.digest())value.append(String.format("%02x",b&255));
            return value.toString();
        } catch(NoSuchAlgorithmException error){throw new IOException(error);}
    }
}
