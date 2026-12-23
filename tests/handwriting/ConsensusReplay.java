// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.handwriting.offline;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.regex.Pattern;

/** Replay cached fusion_replay rows against the current Kotlin ranker, without retraining. */
public final class ConsensusReplay {
    private static final Pattern ITEM = Pattern.compile("(.):([0-9.eE+\\-]+)");

    public static void main(String[] args) throws Exception {
        var f = HandwritingFusion.INSTANCE;
        var totals = new LinkedHashMap<String, int[]>();
        for (String path : args) for (String row : Files.readAllLines(Path.of(path))) {
            String[] fields = row.split("\t", -1);
            if (fields.length != 8) throw new IllegalArgumentException("Invalid replay row");
            String group = fields[0], gold = fields[1], raw = fields[6], old = fields[7];
            var tracks = new ArrayList<HandwritingFusion.Track>();
            var images = new ArrayList<HandwritingFusion.Image>();
            var matcher = ITEM.matcher(fields[3]);
            while (matcher.find()) tracks.add(new HandwritingFusion.Track(
                matcher.group(1), Float.parseFloat(matcher.group(2))));
            matcher = ITEM.matcher(fields[4]);
            while (matcher.find()) images.add(new HandwritingFusion.Image(
                matcher.group(1), Float.parseFloat(matcher.group(2))));
            List<String> shapes = fields[5].codePoints().mapToObj(Character::toString).toList();
            var fused = f.fuse(tracks, images, .55f, .45f, 10);
            String current = raw;
            // Preserve earlier structural overrides. Their scores are intentionally out of order.
            if (!fused.isEmpty() && raw.startsWith(fused.get(0).getText())) {
                var ranked = f.corroborate(fused, tracks, images, shapes, !fields[2].equals("single"));
                current = ranked.get(0).getText();
            }
            int[] stat = totals.computeIfAbsent(group, k -> new int[5]);
            stat[0]++;
            if (old.startsWith(gold)) stat[1]++;
            if (current.startsWith(gold)) stat[2]++;
            if (current.startsWith(gold) && !old.startsWith(gold)) stat[3]++;
            if (!current.startsWith(gold) && old.startsWith(gold)) stat[4]++;
        }
        totals.forEach((group, counts) -> System.out.println(group + " " + java.util.Arrays.toString(counts)));
    }
}
