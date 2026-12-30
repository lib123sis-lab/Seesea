// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.clipboard;

import org.fcitx.fcitx5.android.data.clipboard.sync.ImagePayload;
import java.io.*;
import java.security.*;
import java.util.UUID;

/** Immutable content-addressed images. The database index, not directory enumeration, owns pins. */
public final class PinnedImageAssets {
    private PinnedImageAssets() {}
    public interface DirectorySync { void sync(File directory) throws IOException; }
    public static final class Asset {
        public final String name, mime; public final long bytes;
        Asset(String name,String mime,long bytes) { this.name=name;this.mime=mime;this.bytes=bytes; }
    }
    public static boolean validName(String name) { return name!=null && name.matches("[a-f0-9]{64}\\.(png|jpg)"); }
    public static void requirePlain(File file) throws IOException {
        File cursor=file.getAbsoluteFile();
        while(cursor!=null) {
            if(!cursor.getCanonicalFile().equals(cursor)) throw new IOException("图片路径包含链接");
            cursor=cursor.getParentFile();
        }
        if(!file.isFile()) throw new IOException("图片文件不可用");
    }
    public static File ensureDirectory(File base,DirectorySync sync) throws IOException {
        if(!base.isDirectory() || !base.getAbsoluteFile().equals(base.getCanonicalFile()))throw new IOException("图片根目录不可用");
        File parent=base;
        for(String part:new String[]{"clipboard-pinned","images"}) {
            File child=new File(parent,part);
            if(!child.getCanonicalFile().equals(child.getAbsoluteFile()))throw new IOException("图片目录包含链接");
            if(!child.isDirectory() && !child.mkdir())throw new IOException("无法创建图片目录");
            sync.sync(parent); // Persist every newly created directory entry, including after a previous interrupted attempt.
            parent=child;
        }
        return parent;
    }
    public static boolean available(File file,long bytes) {
        try { requirePlain(file); return bytes>0 && bytes<=ImagePayload.MAX_DATA && file.length()==bytes; }
        catch(IOException|IllegalArgumentException unsafe) { return false; }
    }
    public static byte[] read(File file) throws IOException {
        requirePlain(file);
        if(file.length()<1 || file.length()>ImagePayload.MAX_DATA) throw new IOException("图片大小超过限制");
        try(InputStream input=new FileInputStream(file); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] buffer=new byte[8192];int n;
            while((n=input.read(buffer))!=-1) { if(n==0)continue;
                if(n>ImagePayload.MAX_DATA-out.size()) throw new IOException("图片大小超过限制");
                out.write(buffer,0,n);
            }
            return out.toByteArray();
        }
    }
    private static Asset inspect(byte[] bytes) {
        int format=bytes.length>0 && (bytes[0]&255)==137 ? ImagePayload.PNG : ImagePayload.JPEG;
        ImagePayload.Info info=ImagePayload.inspect(ImagePayload.pack(format,bytes));
        return new Asset(nameOf(bytes,info),info.mime,bytes.length);
    }
    public static String nameOf(byte[] bytes, ImagePayload.Info info) {
        try {
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(bytes);StringBuilder name=new StringBuilder();
            for(byte b:hash)name.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
            name.append(info.format==ImagePayload.PNG?".png":".jpg");
            return name.toString();
        } catch(NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    public static Asset inspect(File file) throws IOException { return inspect(read(file)); }
    public static File publish(File directory,File source,String expectedName,DirectorySync sync) throws IOException {
        if(!validName(expectedName))throw new IOException("图片名称不合法");
        File dir=directory.getCanonicalFile();
        if(!directory.getAbsoluteFile().equals(dir)||!dir.isDirectory())throw new IOException("图片目录不可用");
        byte[] bytes=read(source); Asset asset=inspect(bytes);
        if(!asset.name.equals(expectedName))throw new IOException("图片摘要或格式不匹配");
        File target=new File(dir,expectedName);
        if(target.exists() || java.util.Arrays.asList(dir.list()).contains(expectedName)) {
            if(!inspect(target).name.equals(expectedName))throw new IOException("已有图片损坏，未覆盖");
            sync.sync(dir); return target;
        }
        File pending=new File(dir,"pending-"+UUID.randomUUID()+".stage");
        try {
            try(FileOutputStream output=new FileOutputStream(pending)){output.write(bytes);output.getFD().sync();}
            if(!pending.renameTo(target))throw new IOException("无法发布钉住图片");
            sync.sync(dir); return target;
        } finally { if(pending.exists())pending.delete(); }
    }
}
