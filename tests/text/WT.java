package pl.dyktafon;

import java.io.*;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Computer test of Text (2.17, TinyASR: live words while recording, then one full pass with paragraphs and word times): with a stand-in for
 * TinyASR, then real TinyASR on a speech file through the app's JNI. Run: bash tests/text/run.sh
 */
final class WT {
    static int bad;
    static void ok(String what, boolean good) { if (!good) { bad++; System.out.println("FAIL " + what); } }
    static String w(String t, double s) { return "{\"text\":\"" + t + "\",\"start\":" + s + ",\"end\":" + (s + 0.3) + "}"; }
    static boolean loud(short[] p, int n) { long e = 0; for (int i = 0; i < n; i++) e += Math.abs(p[i]); return e / n > 500; }

    /** Stand-in for TinyASR: a word for each loud second it hears, live and in the full pass; a paragraph after 5 s. */
    static final class Fake implements Text.Engine {
        int lives, files, livePushed, filePushed; final List<String> fileWords = new ArrayList<>();
        @Override public int detect(float[] x, int n) { for (int i = 0; i < n; i++) if (Math.abs(x[i]) > 0.05) return Asr.PL; return 0; }
        @Override public long liveNew(int lang, String title, String words) { lives++; livePushed = 0; return 1; }
        @Override public String livePush(long s, short[] pcm, int n) {
            livePushed++; if (!loud(pcm, n)) return null;
            return livePushed % 25 == 0 ? "[{\"type\":\"commit\",\"words\":[" + w("live" + livePushed / 25, (livePushed - 1) * 0.04) + "]}]" : "[{\"type\":\"partial\",\"open\":[" + w("może", 0) + "],\"tail\":[]}]";
        }
        @Override public String liveFinish(long s) { return "[]"; }
        @Override public void liveFree(long s) {}
        @Override public long fileNew(int lang, String title, String words) { files++; filePushed = 0; fileWords.clear(); fileWords.add(title + "|" + words); return 2; }
        @Override public String filePush(long f, float[] x, int n) {
            StringBuilder b = new StringBuilder();
            for (int k = 0; k + 16000 <= n; k += 16000) {
                double e = 0; for (int i = k; i < k + 16000; i++) e += Math.abs(x[i]);
                double t = filePushed / 16000.0 + k / 16000.0;
                if (e / 16000 > 0.05) { if (b.length() > 0) b.append(','); b.append(t >= 5 && t < 6 ? "{\"text\":\"\\n\\n\",\"start\":" + t + ",\"end\":" + t + ",\"join\":true}," : "").append(w("słowo" + (int) t, t + 0.1)); }
            }
            filePushed += n; return b.length() == 0 ? null : "[" + b + "]";
        }
        @Override public String fileFinish(long f) { return null; }
        @Override public void fileFree(long f) {}
    }

    static short[] frame(boolean speech, long k0) { short[] f = new short[Text.FRAME]; for (int j = 0; j < f.length; j++) f[j] = (short) (speech ? 3000 * Math.sin((k0 + j) * 0.06) : 0); return f; }

    public static void main(String[] a) throws Exception {
        File dir = Files.createTempDirectory("wt").toFile(); Text.spool = new File(dir, "spool");

        // TinyASR's JSON
        List<Asr.Word> ws = Asr.words("[{\"text\":\"Ala,\",\"start\":0.1,\"end\":0.4},{\"text\":\"\\\"ma\\\"\",\"start\":0.5,\"end\":0.7}][{\"text\":\"\\n\\n\",\"start\":0.8,\"end\":0.8,\"join\":true},{\"text\":\"kota\\u0105.\",\"start\":1.25,\"end\":1.6}]");
        ok("words read, escapes and paragraph marks: " + ws.size(), ws.size() == 4 && ws.get(1).text.equals("\"ma\"") && ws.get(2).text.equals("\n\n") && ws.get(3).text.equals("kotaą.") && ws.get(3).start == 1.25);
        List<Asr.Word>[] ev = Asr.events("[{\"type\":\"commit\",\"words\":[" + w("Dzień", 1) + "," + w("dobry.", 1.4) + "]},{\"type\":\"partial\",\"open\":[" + w("zaczy", 2) + "],\"tail\":[]},{\"type\":\"eou\",\"at\":3.1,\"p\":0.93}]");
        ok("live events: committed and not yet final", ev[0].size() == 2 && ev[1].size() == 1 && ev[1].get(0).text.equals("zaczy"));

        // the text file: paragraphs with times, and the words file
        List<Asr.Word> pw = new ArrayList<>(); pw.add(new Asr.Word("Dzień", 0.5, 0.8)); pw.add(new Asr.Word("dobry.", 0.9, 1.2)); pw.add(new Asr.Word("\n\n", 61, 61)); pw.add(new Asr.Word("Punkt", 61.2, 61.5)); pw.add(new Asr.Word("drugi.", 61.6, 62)); pw.add(new Asr.Word("Po", 75, 75.2)); pw.add(new Asr.Word("przerwie.", 75.3, 75.8));
        String md = Transcript.markdown("Spotkanie", "About.", pw);
        ok("paragraphs, each with its time; a long pause starts one too: " + md.replace("\n", "/"), md.equals("# Spotkanie\n\nAbout.\n\n[0:00] Dzień dobry.\n\n[1:01] Punkt drugi.\n\n[1:15] Po przerwie.\n\n"));
        String wj = Transcript.wordsJson(pw);
        ok("words file: times and paragraph marks: " + wj, wj.startsWith("[[0.50,\"Dzień\"],[0.90,\"dobry.\"],[61.00,\"\\n\\n\"],[61.20,\"Punkt\"]"));

        // the full pass keeps recording times across sound voice activation left out
        Fake fk = new Fake(); Text.Pass p = new Text.Pass(fk, Asr.PL, "Kowalski", "Nowak, Zabrze"); long k = 0;
        for (int i = 0; i < 50; i++, k += 640) p.push(frame(true, k), i * 0.04);            // 0-2 s
        for (int i = 0; i < 50; i++, k += 640) p.push(frame(true, k), 10 + i * 0.04);       // 10-12 s in the recording
        List<Asr.Word> pr = p.finish();
        ok("word hints given: " + fk.fileWords.get(0), fk.fileWords.get(0).equals("Kowalski|Nowak, Zabrze"));
        ok("times are the recording's, across a gap: " + pr.size() + " " + (pr.size() > 2 ? pr.get(2).start : -1), pr.size() == 4 && Math.abs(pr.get(2).start - 10.1) < 0.01);
        ok("a recording name gives the hint, a date name none", Text.hint("Spotkanie_z_Kowalskim.dred").equals("Spotkanie z Kowalskim") && Text.hint("2026-12-30_10-00-00_DRED-small.dred").isEmpty());

        // a recording: live words, then the full pass, then the spool is empty
        Fake f = new Fake(); File rec = new File(dir, "nagranie.dred"); rec.createNewFile();
        Text t = new Text(f, Asr.EITHER, rec, "About.", "Nowak"); k = 0; boolean sawLive = false;
        for (int i = 0; i < 400; i++, k += 640) { t.offer(frame(i >= 25 && i < 375, k), Text.FRAME, i * 0.04); if (i % 50 == 0) { Thread.sleep(20); sawLive |= Text.last != null; } }
        CountDownLatch done = new CountDownLatch(1); t.end(done::countDown);
        ok("recording text finished", done.await(30, TimeUnit.SECONDS));
        String tm = new String(Files.readAllBytes(Transcript.of(rec).toPath()), "UTF-8");
        ok("live words shown while recording", sawLive);
        ok("language found once speech came, one live session: " + f.lives, f.lives == 1);
        ok("the full pass wrote the text, with paragraphs: " + tm.replace("\n", "/"), tm.contains("[0:01] słowo1") && tm.contains("[0:05] słowo5") && !tm.contains("live"));
        ok("word times written", Transcript.wordsOf(rec).exists() && new String(Files.readAllBytes(Transcript.wordsOf(rec).toPath()), "UTF-8").contains("[1.10,\"słowo1\"]"));
        ok("spool emptied: " + String.join(",", Text.spool.list()), Text.spool.list().length == 0 && !Text.busy());

        // sound a closed app left in the spool is written at the next start
        { File r2 = new File(dir, "left.dred"); r2.createNewFile(); Text.spool.mkdirs();
          try (DataOutputStream o = new DataOutputStream(new FileOutputStream(new File(Text.spool, "7.txm")))) { o.writeUTF(r2.getPath()); o.writeUTF("About."); o.writeUTF(""); o.writeInt(Asr.PL); }
          try (DataOutputStream o = new DataOutputStream(new FileOutputStream(new File(Text.spool, "7.snd")))) { k = 0; for (int i = 0; i < 100; i++, k += 640) { o.writeFloat(60 + i * 0.04f); for (short v : frame(true, k)) o.writeShort(v); } }
          new FileOutputStream(new File(Text.spool, "1.pcm")).close(); // Whisper's leftover
          Text.resume(new Fake());
          for (int i = 0; i < 100 && (Text.busy() || Text.spool.list().length > 0); i++) Thread.sleep(50);
          String lt = Transcript.of(r2).exists() ? new String(Files.readAllBytes(Transcript.of(r2).toPath()), "UTF-8") : "";
          ok("left sound written at the next start, at its time: " + lt.replace("\n", "/"), lt.contains("[1:00] słowo0") && Text.spool.list().length == 0);
        }

        if (a.length >= 2) { // real TinyASR, as the phone runs it
            byte[] wv = Files.readAllBytes(new File(a[1]).toPath()); int n = (wv.length - 44) / 2;
            short[] pcm = new short[n]; for (int i = 0; i < n; i++) pcm[i] = (short) ((wv[44 + 2 * i] & 255) | wv[45 + 2 * i] << 8);
            File models = new File(a[0]); Asr.Model m = new Asr.Model(new File(dir, "asr"), nm -> new FileInputStream(new File(models, nm.substring(4))));
            File sp = new File(dir, "speech.dred"); sp.createNewFile(); Text.last = null;
            long t0 = System.nanoTime(); Text rt = new Text(m, Asr.EITHER, sp, "About.", "Americans");
            short[] fr = new short[Text.FRAME], q = new short[Text.FRAME]; boolean live = false;
            for (int i = 0; i < 25; i++) rt.offer(q, q.length, i * 0.04);
            for (int i = 0; i + Text.FRAME <= n; i += Text.FRAME) { System.arraycopy(pcm, i, fr, 0, Text.FRAME); rt.offer(fr, fr.length, 1 + i / 16000.0); Thread.sleep(8); live |= Text.last != null; }
            for (int i = 0; i < 50; i++) rt.offer(q, q.length, 1 + n / 16000.0 + i * 0.04);
            CountDownLatch d2 = new CountDownLatch(1); rt.end(d2::countDown); d2.await(300, TimeUnit.SECONDS);
            String text = new String(Files.readAllBytes(Transcript.of(sp).toPath()), "UTF-8"), wd = new String(Files.readAllBytes(Transcript.wordsOf(sp).toPath()), "UTF-8");
            System.out.println("TinyASR on " + new File(a[1]).getName() + " (" + n / 16000 + " s) in " + (System.nanoTime() - t0) / 1_000_000_000 + " s; live: " + Text.last + "\n" + text.trim());
            ok("live words came while the speech was going on", live);
            ok("TinyASR wrote the speech, in English", text.toLowerCase().contains("ask not what your country can do for you"));
            ok("word times are in the recording (speech starts at 1 s): " + wd.substring(0, Math.min(60, wd.length())), wd.matches("^\\[\\[1\\.[0-9]{2},\"And\"\\].*"));
            ok("the models were unpacked once, with their mark", new File(dir, "asr/bundle").exists() && new File(dir, "asr/tinypar.tpar").exists());
        }
        System.out.println(bad == 0 ? "TINYASR TEXT OK" : bad + " TINYASR TEXT FAILURES"); System.exit(bad == 0 ? 0 : 1);
    }
}
