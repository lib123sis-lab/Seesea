import org.fcitx.fcitx5.android.data.lexicon.LexiconMigrationPlan;

/** Plain JVM regression suite; no Android mock is used for migration decisions. */
public final class LexiconMigrationTest {
    static int checks;
    static final String LEGACY = "kbky,1=可不可以\nwzdl,1=我知道了\nzmz,1=怎么做\n";
    static final String HEADER = "# v0.4.2 everyday phrases; existing custom keys preserved\n";
    static void check(boolean ok, String name) {
        checks++;
        if (!ok) throw new AssertionError(name);
    }
    public static void main(String[] args) {
        String fresh = LexiconMigrationPlan.migrate("", LEGACY).text;
        check(fresh.contains("kbky,1=可不可以\n"), "fresh profile gets kbky default");
        check(!fresh.contains("wzdl"), "daily phrases are not all pinned");
        String custom = "# user's own rules\nkbky,2=用户短语\nfoo,1=用户词\n";
        check(LexiconMigrationPlan.migrate(custom, LEGACY).text.equals(custom), "user order/key preserved byte for byte");
        String disabled = "kbky,-1=我已禁用\n";
        check(LexiconMigrationPlan.migrate(disabled, LEGACY).text.equals(disabled), "disabled user kbky is not revived");
        String original = "foo,1=用户词\n\n" + HEADER + LEGACY;
        LexiconMigrationPlan.Result clean = LexiconMigrationPlan.migrate(original, LEGACY);
        check(clean.removedLegacy == 3, "intact source-marked defaults retired");
        check(clean.text.startsWith("foo,1=用户词\n"), "unrelated custom rule preserved");
        check(!clean.text.contains("wzdl"), "old bulk pin removed");
        String occupied = "kbky,1=个人置顶\n\n" + HEADER + "wzdl,1=我知道了\nzmz,1=怎么做\n";
        LexiconMigrationPlan.Result occupiedResult = LexiconMigrationPlan.migrate(occupied, LEGACY);
        check(occupiedResult.removedLegacy == 2, "old migration skipped existing keys");
        check(occupiedResult.text.contains("kbky,1=个人置顶") && !occupiedResult.text.contains("可不可以"), "old user pin retained");
        String edited = "\n" + HEADER + LEGACY.replace("我知道了", "我找到了");
        check(LexiconMigrationPlan.migrate(edited, LEGACY).text.equals(edited), "partially modified legacy block is ambiguous and untouched");
        String noHeader = LEGACY;
        check(LexiconMigrationPlan.migrate(noHeader, LEGACY).text.equals(noHeader), "same-valued user rules without provenance are untouched");
        String appended = original + "bar,1=后来新增\n";
        LexiconMigrationPlan.Result appendedResult = LexiconMigrationPlan.migrate(appended, LEGACY);
        check(appendedResult.removedLegacy == 3 && appendedResult.text.contains("bar,1=后来新增"), "post-install user additions retained");
        check(LexiconMigrationPlan.migrate(fresh, LEGACY).text.equals(fresh), "repeat migration does not duplicate managed block");
        check(LexiconMigrationPlan.migrate("kbky,-2=禁用\r\n", LEGACY).text.equals("kbky,-2=禁用\r\n"), "CRLF unchanged without edits");
        String invalid = "not valid,garbage\n";
        check(LexiconMigrationPlan.migrate(invalid, LEGACY).text.startsWith(invalid), "unrecognized existing data retained");
        System.out.println("LexiconMigrationTest passed " + checks + " assertions");
    }
}
