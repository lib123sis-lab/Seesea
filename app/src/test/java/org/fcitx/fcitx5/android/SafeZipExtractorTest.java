// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android;

import org.fcitx.fcitx5.android.utils.SafeZipExtractor;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.*;
import static org.junit.Assert.*;

public class SafeZipExtractorTest {
 @Rule public TemporaryFolder temp=new TemporaryFolder();
 private byte[] zip(String... pairs)throws Exception {
  ByteArrayOutputStream bytes=new ByteArrayOutputStream();
  try(ZipOutputStream z=new ZipOutputStream(bytes)) {
   for(int i=0;i<pairs.length;i+=2) {z.putNextEntry(new ZipEntry(pairs[i]));z.write(pairs[i+1].getBytes(StandardCharsets.UTF_8));z.closeEntry();}
  }
  return bytes.toByteArray();
 }
 private void extract(File dir,SafeZipExtractor.Limits limits,String... pairs)throws Exception {
  try(ZipInputStream z=new ZipInputStream(new ByteArrayInputStream(zip(pairs)))) {SafeZipExtractor.extract(z,dir,limits);}
 }
 private final SafeZipExtractor.Limits normal=new SafeZipExtractor.Limits(20,1024,4096);
 private void rejected(File dir,SafeZipExtractor.Limits limits,String... pairs)throws Exception {
  try {extract(dir,limits,pairs);fail("Unsafe archive accepted");} catch(IOException expected) {assertNotNull(expected.getMessage());}
 }
 @Test public void nestedUnicodeFilesWithoutDirectoryEntries()throws Exception {
  File dir=temp.newFolder("valid");extract(dir,normal,"external/pinyin/个人.dict","word","metadata.json","{}","empty","");
  assertEquals("word",new String(Files.readAllBytes(new File(dir,"external/pinyin/个人.dict").toPath()),StandardCharsets.UTF_8));
  assertTrue(new File(dir,"empty").isFile());
 }
 @Test public void siblingPrefixTraversalCannotEscape()throws Exception {
  File dir=temp.newFolder("data");rejected(dir,normal,"../data-other/stolen","payload");
  assertFalse(new File(dir.getParentFile(),"data-other").exists());
 }
 @Test public void directoryTraversalCannotCreateOutside()throws Exception {
  File dir=temp.newFolder("root");rejected(dir,normal,"../outside/","");
  assertFalse(new File(dir.getParentFile(),"outside").exists());
 }
 @Test public void absoluteAndWindowsPathsRejected()throws Exception {
  for(String name:new String[]{"/outside","C:/outside","..\\outside\\file"}) {
   rejected(temp.newFolder(),normal,name,"bad");
  }
 }
 @Test public void normalizedDuplicatesRejected()throws Exception {
  File dir=temp.newFolder();rejected(dir,normal,"a","first","./a","second");
  assertEquals("first",new String(Files.readAllBytes(new File(dir,"a").toPath()),StandardCharsets.UTF_8));
 }
 @Test public void streamedSizeAndEntryLimitsEnforced()throws Exception {
  rejected(temp.newFolder(),new SafeZipExtractor.Limits(10,3,10),"big","1234");
  rejected(temp.newFolder(),new SafeZipExtractor.Limits(10,4,5),"a","123","b","456");
  rejected(temp.newFolder(),new SafeZipExtractor.Limits(1,4,10),"a","1","b","2");
 }
 @Test public void existingFilesAreNeverOverwritten()throws Exception {
  File dir=temp.newFolder();File existing=new File(dir,"settings");Files.write(existing.toPath(),"original".getBytes(StandardCharsets.UTF_8));
  rejected(dir,normal,"settings","replacement");assertEquals("original",new String(Files.readAllBytes(existing.toPath()),StandardCharsets.UTF_8));
 }
 @Test public void directoryPayloadCannotBypassInflationLimits()throws Exception {
  rejected(temp.newFolder(),normal,"folder/","hidden payload");
  rejected(temp.newFolder(),normal,"./","hidden payload");
 }
 @Test public void corruptCrcRejectedBeforeImportCommit()throws Exception {
  byte[] payload="known-archive-payload".getBytes(StandardCharsets.US_ASCII);CRC32 crc=new CRC32();crc.update(payload);
  ByteArrayOutputStream out=new ByteArrayOutputStream();
  try(ZipOutputStream z=new ZipOutputStream(out)) {ZipEntry e=new ZipEntry("test");e.setMethod(ZipEntry.STORED);e.setSize(payload.length);e.setCompressedSize(payload.length);e.setCrc(crc.getValue());z.putNextEntry(e);z.write(payload);z.closeEntry();}
  byte[] bytes=out.toByteArray();int offset=30+4;bytes[offset]^=1;
  try(ZipInputStream z=new ZipInputStream(new ByteArrayInputStream(bytes))) {
   try {SafeZipExtractor.extract(z,temp.newFolder(),normal);fail("Invalid CRC accepted");}catch(IOException expected){assertNotNull(expected.getMessage());}
  }
 }
 @Test public void concurrentImportsHaveSeparateStagingDirectories()throws Exception {
  File cache=temp.newFolder();java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(4);
  try {
   java.util.List<java.util.concurrent.Future<File>> pending=new java.util.ArrayList<>();
   for(int i=0;i<32;i++)pending.add(pool.submit(()->SafeZipExtractor.createStagingDirectory(cache)));
   java.util.Set<String> names=new java.util.HashSet<>();
   for(java.util.concurrent.Future<File> task:pending) {File dir=task.get();assertTrue(dir.isDirectory());assertTrue(names.add(dir.getCanonicalPath()));}
   assertEquals(32,names.size());
  } finally {pool.shutdownNow();}
 }
}
