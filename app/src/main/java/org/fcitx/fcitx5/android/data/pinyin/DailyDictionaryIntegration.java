// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.pinyin;

import java.io.*;
import java.util.*;

/** Daily input is part of sc.dict; this small word-only index feeds C3 and speech correction. */
public final class DailyDictionaryIntegration {
    private DailyDictionaryIntegration() {}
    private static final Set<String> PUBLISHED = Set.of(
        "5ac865e40246bbe134bb151a7a902c49e9d5e3685d601365dae6ececd004c41b",
        "c3777e3f2e4871be6d49edcea84d79368b101b0916d13b4003127436b5213398");

    public static List<String> phrases(Reader input) throws IOException {
        BufferedReader reader = new BufferedReader(input);
        LinkedHashSet<String> words = new LinkedHashSet<>();
        String line;
        while ((line = reader.readLine()) != null) {
            String word = line.trim();
            if (!word.isEmpty()) words.add(word);
        }
        return new ArrayList<>(words);
    }

    /** Caller holds the dictionary writer gate. Never touch edited or differently named imports. */
    public static void retirePublishedCopies(File directory) throws IOException {
        for (String name : new String[]{"daily-cn.dict", "daily-cn.dict.disable"}) {
            File file = new File(directory, name);
            if (file.isFile() && file.length() <= 1024 * 1024 &&
                PUBLISHED.contains(PublicDictionaryFiles.hash(file)) && !file.delete())
                throw new IOException("无法移除已合入基础词库的旧日常副本");
        }
    }
}
