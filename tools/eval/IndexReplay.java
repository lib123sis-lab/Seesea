// SPDX-License-Identifier: LGPL-2.1-or-later
// JVM-only source recall probe. No native engine, learning profile or UI ranking.
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.fcitx.fcitx5.android.input.candidates.*;
import org.fcitx.fcitx5.android.input.candidates.horizontal.StableStrip;
import org.fcitx.fcitx5.android.data.lexicon.MixedReadingIndex;
import kotlin.sequences.Sequence;
import org.fcitx.fcitx5.android.data.lexicon.SeeseaLexicon;

final class IndexReplay {
    private static List<String> asset(String name) throws Exception {
        return Files.readAllLines(Path.of("app/src/main/assets", name));
    }

    // Internal Kotlin methods include the Android variant and version suffix.
    private static Object internal(Object receiver, String name, Object... args) throws Exception {
        var method = Arrays.stream(receiver.getClass().getMethods())
            .filter(m -> m.getName().startsWith(name + "$") && m.getParameterCount() == args.length)
            .findFirst().orElseThrow();
        return method.invoke(receiver, args);
    }

    // Compare the shipped rows to the merged table, including repeated words
    // and every pronunciation. Daily additions must stay behind these rows.
    private static void verifyFull(NineKeyFull table, PackedReadings packed) throws Exception {
        int buckets = 0, entries = 0;
        var first = new HashMap<String,String>();
        for (var row : asset("usr/share/fcitx5/pinyin/t9-full.txt")) {
            if (row.isBlank() || row.startsWith("#")) continue;
            int eq = row.indexOf('=');
            var code = row.substring(0, eq);
            var fields = row.substring(eq + 1).split("\\|");
            var actual = table.exactEntries(code);
            for (int i = 0; i < fields.length; i += 2) {
                var hit = actual.get(i / 2);
                if (!fields[i].equals(hit.getFirst()) || !fields[i + 1].equals(hit.getSecond()))
                    throw new AssertionError("Changed bucket " + code + " at " + i / 2);
                entries++;
            }
            buckets++;
        }
        var w = packed.getWords();
        var r = packed.getReadings();
        for (int i = 0; i < w.size(); i++) first.putIfAbsent(w.get(i), r.get(i));
        long before = table.approximateBytes();
        if (table.warmPinyinIndex() != first.size()) throw new AssertionError("Reverse index size");
        first.forEach((word, reading) -> {
            if (!reading.equals(table.pinyinOf(word))) throw new AssertionError("Changed first reading " + word);
        });
        long bytes = table.approximateBytes() - before;
        long slots = w.size() + w.size() / 2 + 1L;
        if (bytes != slots * (w.size() > 0xffffff ? 4 : 3)) throw new AssertionError("Reverse storage " + bytes);
        // Race a real-table rebuild with readers, then check every first pronunciation again.
        internal(table, "releaseReverseIndex");
        if (table.approximateBytes() != before) throw new AssertionError("Reverse not released");
        var pool = java.util.concurrent.Executors.newFixedThreadPool(3);
        try {
            var start = new java.util.concurrent.CountDownLatch(1);
            var rows = List.copyOf(first.entrySet());
            var readers = new ArrayList<java.util.concurrent.Future<?>>();
            for (int thread = 0; thread < 2; thread++) {
                int offset = thread;
                readers.add(pool.submit(() -> {
                    start.await();
                    for (int n = offset; n < rows.size(); n += 2) {
                        var row = rows.get(n);
                        if (!row.getValue().equals(table.pinyinOf(row.getKey())))
                            throw new AssertionError("Concurrent reverse lookup " + n);
                    }
                    return null;
                }));
            }
            start.countDown();
            for (int n = 0; n < 4; n++) {
                Thread.sleep(5);
                internal(table, "releaseReverseIndex");
            }
            for (var reader : readers) reader.get();
        } finally {
            pool.shutdownNow();
        }
        if (table.warmPinyinIndex() != first.size() || table.approximateBytes() != before + bytes)
            throw new AssertionError("Rebuilt reverse table");
        first.forEach((word, reading) -> {
            if (!reading.equals(table.pinyinOf(word))) throw new AssertionError("Rebuilt reading " + word);
        });
        System.out.println("concurrent trim and rebuild verified: " + first.size());
        System.out.println("reverse array bytes " + bytes + " saved " + (slots * 4 - bytes));
        System.out.println("full table: " + buckets + " buckets, " + entries + " entries, " + first.size() + " reverse lookups");
    }

    private static void editCycle(StableStrip strip, String code, List<String> values, int cycle) {
        // Simulate a refreshed engine page with new tickets and a rotated ranking.
        var first = values.toArray(String[]::new);
        strip.apply(code, first, first.clone(), new int[first.length], 4, null);
        Collections.rotate(values, cycle % values.size());
        var refresh = values.toArray(String[]::new);
        var tickets = new int[first.length];
        Arrays.setAll(tickets, i -> cycle + i);
        strip.apply(code, refresh.clone(), refresh, tickets, 4, null);
        for (int i = 0; i < first.length; i++) {
            if (!refresh[i].equals(values.get(tickets[i] - cycle)) || i < 4 && !first[i].equals(refresh[i]))
                throw new AssertionError(code);
        }
        strip.reset();
    }

    // A spelling may segment in several ways. Measure only whether every character
    // is reachable through a valid syllable, not how the sentence model ranks it.
    private static boolean reachable(String code, String text, Map<Character,Set<String>> readings) {
        var positions = new BitSet(code.length()+1);
        positions.set(0);
        for (int i = 0; i < text.length(); i++) {
            var next = new BitSet(code.length()+1);
            for (String key : readings.getOrDefault(text.charAt(i), Set.of())) {
                for (int at = positions.nextSetBit(0); at >= 0; at = positions.nextSetBit(at+1)) {
                    if (code.startsWith(key, at)) next.set(at+key.length());
                }
            }
            if (next.isEmpty()) return false;
            positions = next;
        }
        return positions.get(code.length());
    }

    public static void main(String[] args) throws Exception {
        Sequence<String> rows = asset("lexicon/readings.tsv")::iterator;
        var source = (SeeseaLexicon) internal(SeeseaLexicon.Companion, "parse", rows);
        Sequence<String> compact = source.getRows()::iterator;
        var common = (CommonReadings) internal(CommonReadings.Companion, "build", compact,
            asset("ninekey/initials-priority.txt"), source.getScores());
        var phrase = new MixedReadingIndex(compact);
        PackedReadings packed;
        try (var file = Files.newInputStream(Path.of("app/src/main/assets/lexicon/full.slx"))) {
            packed = PackedReadings.Companion.read(file, file.available());
        }
        var numeric = (NineKeyFull) internal(NineKeyFull.Companion, "fromPacked", packed, source.getDaily());
        if (args.length > 1 && args[1].equals("--verify-full")) verifyFull(numeric, packed);
        var chars = new HashMap<String,String>();
        for (var line : asset("pinyin/syllable-chars.tsv")) {
            var f = line.split("\t");
            if (f.length >= 2) chars.put(f[0], f[1]);
        }
        var alphabet = new HashMap<Character,Set<String>>();
        var digits = new HashMap<Character,Set<String>>();
        chars.forEach((key, text) -> {
            if (!key.matches("[a-z]+")) return;
            var number = NineKeyCandidateRules.INSTANCE.encodeDigits(key);
            for (char c : text.toCharArray()) {
                alphabet.computeIfAbsent(c, unused -> new HashSet<>()).add(key);
                digits.computeIfAbsent(c, unused -> new HashSet<>()).add(number);
            }
        });
        var stats = new TreeMap<String,int[]>();
        int cycles = 0;
        var strip = new StableStrip();
        try (var input = Files.newBufferedReader(Path.of(args[0]))) {
            if (!"category\tlayout\tmode\tcode\ttarget\tsource".equals(input.readLine()))
                throw new IllegalArgumentException("Expected replay.py TSV");
            String line;
            while ((line = input.readLine()) != null) {
                var a = line.split("\t");
                String code = a[3], target = a[4];
                boolean nine = a[1].equals("9");
                if (Set.of("english","bilingual").contains(a[2]) || Set.of("游戏扩展包","音乐曲名").contains(a[0])
                    || nine && target.length() == 1) continue;
                var key = a[1]+"/"+a[2]+"/"+(target.length()==1?"char":"word");
                var counts = stats.computeIfAbsent(key, k -> new int[5]);
                counts[0]++;
                if (a[2].equals("sentence")) {
                    if (reachable(code, target, nine ? digits : alphabet)) counts[1]++;
                    continue;
                }
                var values = new LinkedHashSet<>(common.lookup(code, true).getWords());
                if (nine) {
                    if (code.length() <= 6) values.addAll(common.extraInitials(code, values, Collections.emptySet(), common.lookup(code, true).getGridOnly()));
                    else if (code.length() <= 8) values.addAll(common.lookup(code, true).getGridOnly());
                    values.addAll(numeric.dailyShortWords(code));
                    for (var entry : numeric.exactEntries(code)) values.add(entry.getFirst());
                } else {
                    if (code.length() == 2 && !chars.containsKey(code)) values.addAll(common.letterTail(code, values.toArray(String[]::new)));
                    for (var hit : phrase.lookup(code, true)) values.add(hit.getWord());
                    values.addAll(numeric.spelledWords(code, 32));
                    if (!chars.containsKey(code)) values.addAll(common.lookup(code, true).getGridOnly());
                }
                if (!nine && target.length() == 1)
                    chars.getOrDefault(code, "").codePoints().forEach(cp -> values.add(Character.toString(cp)));
                int rank = 0;
                for (String word : values) {
                    rank++;
                    if (word.equals(target)) {
                        if (rank == 1) counts[2]++;
                        if (rank <= 3) counts[3]++;
                        if (rank <= 5) counts[4]++;
                        break;
                    }
                    if (rank >= 5) break;
                }
                if (values.contains(target)) counts[1]++;
                else if (Arrays.asList(args).contains("--misses")) System.err.println(line);
                if (cycles < 5000 && values.size() >= 2)
                    editCycle(strip, code, new ArrayList<>(values), ++cycles);
            }
        }
        stats.forEach((key, v) -> System.out.println(key+" "+v[1]+"/"+v[0]+
            (key.contains("/sentence/") ? "" : " index-top1/3/5 "+v[2]+"/"+v[3]+"/"+v[4])));
        if (cycles > 0) System.out.println("stable-ticket refresh cycles " + cycles);
    }
}
