// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Stream the native converter's text format; never rewrite the source in place. */
public final class DictionaryTextEditor {
    private DictionaryTextEditor() {}
    public static final class Entry {
        public final String word, pinyin, cost;
        private Entry(String word, String pinyin, String cost) {
            this.word = word; this.pinyin = pinyin; this.cost = cost;
        }
        boolean sameKey(Entry other) { return word.equals(other.word) && pinyin.equals(other.pinyin); }
    }
    public static final class Page {
        public final List<Entry> entries;
        public final boolean hasMore;
        Page(List<Entry> entries, boolean more) { this.entries = entries; this.hasMore = more; }
    }
    public static Entry addition(String word, String pinyin) {
        word = word.trim();
        pinyin = pinyin.trim().toLowerCase(Locale.ROOT).replace("ü", "v").replace("u:", "v")
            .replaceAll("\\s+", "'");
        if (!word.matches("\\S+") || !pinyin.matches("[a-z]+(?:'[a-z]+)*"))
            throw new IllegalArgumentException("请填写词语和不带声调的拼音，音节用空格分开");
        return new Entry(word, pinyin, "0");
    }
    private static Entry parse(String line) throws IOException {
        String[] fields = line.trim().split("\\s+");
        if (fields.length != 3) throw new IOException("词库文本格式不兼容，原词库未修改");
        return new Entry(fields[0], fields[1], fields[2]);
    }
    private static BufferedReader reader(File file) throws IOException {
        return new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
    }
    public static Page page(File source, String query, int offset, int limit) throws IOException {
        if (offset < 0 || limit < 1 || limit > 200) throw new IllegalArgumentException("Invalid page");
        List<Entry> entries = new ArrayList<>();
        int skipped = 0;
        query = query.trim().toLowerCase(Locale.ROOT);
        try (BufferedReader input = reader(source)) {
            String line;
            while ((line = input.readLine()) != null) {
                if (line.trim().isEmpty() || line.startsWith("#")) continue;
                Entry entry = parse(line);
                if (!entry.word.toLowerCase(Locale.ROOT).contains(query) && !entry.pinyin.contains(query)) continue;
                if (skipped++ < offset) continue;
                if (entries.size() == limit) return new Page(entries, true);
                entries.add(entry);
            }
        }
        return new Page(entries, false);
    }
    public static void rewrite(File source, File output, Entry add, Entry remove) throws IOException {
        if (source.getCanonicalFile().equals(output.getCanonicalFile()) || (add == null) == (remove == null))
            throw new IllegalArgumentException("Use a separate edited file and one operation");
        boolean removed = false;
        try (BufferedReader input = reader(source);
             BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(output), StandardCharsets.UTF_8))) {
            String line;
            while ((line = input.readLine()) != null) {
                if (!line.trim().isEmpty() && !line.startsWith("#")) {
                    Entry entry = parse(line);
                    if (add != null && add.sameKey(entry)) throw new IllegalArgumentException("此词语和拼音已在词库中");
                    if (remove != null && remove.sameKey(entry)) { removed = true; continue; }
                }
                // Preserve all other rows and their original native scores.
                writer.write(line); writer.write('\n');
            }
            if (add != null) { writer.write(add.word + " " + add.pinyin + " " + add.cost); writer.write('\n'); }
            if (remove != null && !removed) throw new IllegalArgumentException("词条已发生变化，请刷新后重试");
        }
    }
}
