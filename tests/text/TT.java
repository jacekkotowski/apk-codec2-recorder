package pl.dyktafon;

/** Computer test of Transcript (2.10, the text beside a recording). Run: bash tests/text/run.sh */
final class TT {
    static int bad;
    static void eq(String what, Object want, Object got) { if (!java.util.Objects.equals(want, got)) { bad++; System.out.println("FAIL " + what + ": wanted [" + want + "], got [" + got + "]"); } }
    public static void main(String[] a) {
        eq("time under a minute", "0:07", Transcript.time(7.9));
        eq("time in minutes", "12:05", Transcript.time(725));
        eq("time from an hour on", "1:02:03", Transcript.time(3723));
        eq("no negative time", "0:00", Transcript.time(-3));
        eq("the text sits beside the recording", "2026-12-28_DRED-small.md", Transcript.of(new java.io.File("/x/2026-12-28_DRED-small.dred")).getName());
        Transcript t = new Transcript("rec", "About.");
        t.add(0, "  Dzień dobry  "); t.add(12.4, ""); t.add(65, null); t.add(65, "test one two");
        eq("empty parts are left out", 2, t.parts());
        eq("markdown with times", "# rec\n\nAbout.\n\n[0:00] Dzień dobry\n\n[1:05] test one two\n\n", t.markdown());
        String md = t.markdown(), s1 = Transcript.withSummary(md, "  Short.  ");
        eq("summary after the first paragraph", "# rec\n\nAbout.\n\n## Summary\n\nShort.\n\n## Text\n\n[0:00] Dzień dobry\n\n[1:05] test one two\n\n", s1);
        eq("a new summary replaces the old one", Transcript.withSummary(md, "Other."), Transcript.withSummary(s1, "Other."));
        eq("Whisper's non-speech left out", null, Scribe.clean(" [MUZYKA] (applause) ... "));
        eq("subtitle credits left out", null, Scribe.clean("Napisy stworzone przez społeczność Amara.org"));
        eq("speech kept, notes taken out", "Dzień dobry, zaczynamy.", Scribe.clean(" Dzień dobry, [śmiech] zaczynamy. "));
        System.out.println(bad == 0 ? "TEXT OK" : bad + " TEXT FAILURES"); System.exit(bad == 0 ? 0 : 1);
    }
}
