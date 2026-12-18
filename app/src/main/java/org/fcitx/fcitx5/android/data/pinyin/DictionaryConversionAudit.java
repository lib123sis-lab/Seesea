/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.pinyin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** Compare converter output with actual binary roundtrip, without guessing valid syllables. */
public final class DictionaryConversionAudit {
    public final int sourceEntries, importedEntries, omittedEntries, duplicateEntries;
    public final List<String> omittedExamples;
    private static final Pattern ENTRY = Pattern.compile("^(.*)\\s+(\\S+)\\s+([-+0-9.eE]+)$");

    private DictionaryConversionAudit(Map<String,String> source, Set<String> actual, int rows) {
        sourceEntries = source.size();
        int accepted = 0, omitted = 0;
        List<String> examples = new ArrayList<>();
        for (Map.Entry<String,String> item : source.entrySet()) {
            if (actual.contains(item.getKey())) accepted++;
            else { omitted++; if (examples.size() < 5) examples.add(item.getValue()); }
        }
        importedEntries = accepted;
        omittedEntries = omitted;
        duplicateEntries = rows - source.size();
        omittedExamples = Collections.unmodifiableList(examples);
    }

    public static DictionaryConversionAudit compare(File source, File roundtrip) throws IOException {
        Map<String,String> expected = new LinkedHashMap<>();
        int rows = read(source, expected);
        Map<String,String> actual = new HashMap<>();
        read(roundtrip, actual);
        return new DictionaryConversionAudit(expected, actual.keySet(), rows);
    }

    private static int read(File file, Map<String,String> entries) throws IOException {
        int rows = 0;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                rows++;
                Matcher match = ENTRY.matcher(line);
                if (match.matches()) entries.put(match.group(1) + "\t" + match.group(2), match.group(1));
                else entries.put("invalid\t" + line, line);
            }
        }
        return rows;
    }
}
