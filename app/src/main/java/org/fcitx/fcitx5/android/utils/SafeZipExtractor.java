// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.utils;

import java.io.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Extract only into an owned staging directory; callers validate before importing.
 * This does not make the later multi-directory restore transaction atomic.
 */
public final class SafeZipExtractor {
 private SafeZipExtractor() {}
 public static final class Limits {
  public final int entries;
  public final long fileBytes,totalBytes;
  public Limits(int entries,long fileBytes,long totalBytes) {
   if(entries<=0||fileBytes<=0||totalBytes<=0)throw new IllegalArgumentException("ZIP limits");
   this.entries=entries;this.fileBytes=fileBytes;this.totalBytes=totalBytes;
  }
 }
 public static final Limits DEFAULT_LIMITS=new Limits(20000,512L*1024*1024,1024L*1024*1024);
 public static File createStagingDirectory(File parent)throws IOException {
  if(!parent.isDirectory())throw new IOException("导入缓存目录不可用");
  File directory=new File(parent,"fcitx-import-"+UUID.randomUUID());
  if(!directory.mkdir())throw new IOException("无法创建独立导入临时目录");
  return directory;
 }
 public static List<File> extract(ZipInputStream input,File destination)throws IOException {
  return extract(input,destination,DEFAULT_LIMITS);
 }
 public static List<File> extract(ZipInputStream input,File destination,Limits limits)throws IOException {
  Objects.requireNonNull(input);Objects.requireNonNull(limits);
  File root=destination.getCanonicalFile();
  if(!root.isDirectory()&&!root.mkdirs())throw new IOException("无法创建导入临时目录");
  String prefix=root.getPath()+File.separator;
  Set<String> seen=new HashSet<>();long total=0;int count=0;
  byte[] buffer=new byte[65536];ZipEntry entry;
  while((entry=input.getNextEntry())!=null) {
   if(++count>limits.entries)throw new IOException("压缩包条目过多，未导入");
   String name=entry.getName().replace('\\','/');
   if(name.isEmpty()||name.startsWith("/")||name.indexOf(':')>=0||name.indexOf('\0')>=0)
    throw new IOException("压缩包包含不合法的文件路径");
   File file=new File(root,name).getCanonicalFile();
   if(!file.getPath().startsWith(prefix)) {
    // Some legitimate producers include a single ./ directory entry.
    if(file.equals(root)&&entry.isDirectory()) {emptyDirectory(input);input.closeEntry();continue;}
    throw new IOException("压缩包路径超出导入临时目录");
   }
   if(!seen.add(file.getPath()))throw new IOException("压缩包包含重复文件路径");
   if(entry.isDirectory()) {
    emptyDirectory(input);
    if(!file.isDirectory()&&!file.mkdirs())throw new IOException("压缩包目录冲突或无法创建");
   } else {
    long declared=entry.getSize();
    if(declared>limits.fileBytes||declared>limits.totalBytes-total)
     throw new IOException("压缩包解压大小超过限制，未导入");
    File parent=file.getParentFile();
    if(!parent.isDirectory()&&!parent.mkdirs())throw new IOException("无法创建压缩包文件目录");
    if(!file.createNewFile())throw new IOException("压缩包文件已存在，拒绝覆盖");
    long written=0;
    try(OutputStream output=new FileOutputStream(file)) {
     int n;
     while((n=input.read(buffer))!=-1) {
      if(n==0)continue;
      if(n>limits.fileBytes-written||n>limits.totalBytes-total)
       throw new IOException("压缩包解压大小超过限制，未导入");
      output.write(buffer,0,n);written+=n;total+=n;
     }
    }
   }
   input.closeEntry();
  }
  File[] files=root.listFiles();
  if(files==null)throw new IOException("无法读取导入临时目录");
  return Arrays.asList(files);
 }
 private static void emptyDirectory(ZipInputStream input)throws IOException {
  // closeEntry() alone would silently inflate an unbounded payload hidden in a directory.
  if(input.read()!=-1)throw new IOException("压缩包目录条目包含非法数据");
 }
}
