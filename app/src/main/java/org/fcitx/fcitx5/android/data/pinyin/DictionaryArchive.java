// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Extract native dictionaries only into the importer's already-owned staging directory. */
public final class DictionaryArchive {
    private DictionaryArchive() {}
    public static List<File> extract(File archive) throws IOException {
        List<File> files = new ArrayList<>();
        long total = 0;
        try (ZipFile zip = new ZipFile(archive)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            byte[] buffer = new byte[8192];
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String path = entry.getName().replace('\\', '/');
                if (!path.endsWith(".dict") && !path.endsWith(".dict.disable")) continue;
                if (path.startsWith("/") || Arrays.asList(path.split("/")).contains(".."))
                    throw new IOException("压缩包中的词库路径无效");
                String name = path.substring(path.lastIndexOf('/') + 1);
                if (!name.matches("[^\\\\/:\\p{Cntrl}]+\\.dict(?:\\.disable)?") || files.size() >= 32)
                    throw new IOException("压缩包中的词库文件名或数量不支持");
                File output = new File(archive.getParentFile(), name);
                if (output.exists()) throw new IOException("压缩包中有重复词库文件名：" + name);
                try (InputStream input = zip.getInputStream(entry); OutputStream out = new FileOutputStream(output)) {
                    long count = 0; int read;
                    while ((read = input.read(buffer)) != -1) {
                        count += read; total += read;
                        if (count > 64L * 1024 * 1024 || total > 256L * 1024 * 1024)
                            throw new IOException("解压后的词库超过支持的大小");
                        out.write(buffer, 0, read);
                    }
                }
                files.add(output);
            }
        }
        if (files.isEmpty()) throw new IOException("ZIP 中没有可导入的 .dict 词库");
        return files;
    }
}
