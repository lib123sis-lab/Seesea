// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.lexicon;

import java.util.HashSet;
import java.util.Set;

/** Pure migration decisions. Unknown/user-edited legacy content is never deleted. */
public final class LexiconMigrationPlan {
    private static final String LEGACY_HEADER = "# v0.4.2 everyday phrases; existing custom keys preserved\n";
    private static final String BEGIN = "# fcitx-system-defaults v043 begin; source=lexicon/defaults-v043.txt\n";
    private static final String END = "# fcitx-system-defaults v043 end\n";
    private LexiconMigrationPlan() {}
    public static final class Result {
        public final String text;
        public final int removedLegacy;
        public Result(String text, int removedLegacy) { this.text = text; this.removedLegacy = removedLegacy; }
    }
    public static Result migrate(String existing, String legacyDefaults) {
        String migrated = existing;
        int removed = 0;
        int start = existing.indexOf(LEGACY_HEADER);
        // A complete, unmodified generated block is the only trustworthy legacy provenance.
        // A native save can discard comments: in that case leave all rules alone.
        if (start >= 0 && (start == 0 || existing.charAt(start - 1) == '\n')
                && existing.indexOf(LEGACY_HEADER, start + 1) < 0) {
            String prefix = existing.substring(0, start);
            Set<String> occupied = keys(prefix);
            StringBuilder expected = new StringBuilder();
            int count = 0;
            for (String row : legacyDefaults.split("\n")) {
                int comma = row.indexOf(',');
                if (comma > 0 && occupied.add(row.substring(0, comma))) {
                    expected.append(row).append('\n');
                    count++;
                }
            }
            int body = start + LEGACY_HEADER.length();
            if (count > 0 && existing.startsWith(expected.toString(), body)) {
                migrated = prefix + existing.substring(body + expected.length());
                removed = count;
            }
        }
        // Negative/disabled entries reserve their key too; users always own their input code.
        if (!keys(migrated).contains("kbky")) {
            if (!migrated.isEmpty() && !migrated.endsWith("\n")) migrated += "\n";
            migrated += BEGIN + "kbky,1=可不可以\n" + END;
        }
        return new Result(migrated, removed);
    }

    private static Set<String> keys(String text) {
        Set<String> result = new HashSet<>();
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("#") || line.startsWith(";")) continue;
            int comma = line.indexOf(',');
            if (comma > 0) result.add(line.substring(0, comma).trim());
        }
        return result;
    }
}
