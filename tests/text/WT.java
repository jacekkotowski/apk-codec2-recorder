package pl.dyktafon;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Computer test of Scribe (2.11, text with Whisper): where the sound is cut, with a stand-in for Whisper; then, given a model and the
 * library built for this computer, real Whisper on a speech file. Run: bash tests/text/run.sh [model.bin speech.wav]
 */
final class WT {
    static int bad;
    static void ok(String what, boolean good) { if (!good) { bad++; System.out.println("FAIL " + what); } }

    /** Stand-in for Whisper: notes each stretch, optionally slow. */
    static final class Fake implements Scribe.Engine {
        final List<double[]> got = new ArrayList<>(); final int ms;
        Fake(int ms) { this.ms = ms; }
        @Override public String[] run(float[] pcm, int n, int lang, String prompt) {
            double e = 0; for (int i = 0; i < n; i++) e += pcm[i] * pcm[i];
            synchronized (got) { got.add(new double[]{n / 16000.0, 32768 * Math.sqrt(e / n)}); }
            try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
            return new String[]{"pl", "słowa " + got.size()};
        }
        @Override public void close() {}
    }

    /** Feeds a plan of {seconds, speech 0/1} as raw sound in 40 ms pieces: quiet noise, or a loud warbling tone for speech. */
    static Scribe feed(Scribe s, double[][] plan, boolean sync) throws InterruptedException {
        java.util.Random r = new java.util.Random(1); short[] f = new short[Scribe.FRAME]; double at = 0; long k = 0;
        for (double[] p : plan) {
            for (int i = 0; i < Math.round(p[0] / 0.04); i++) {
                for (int j = 0; j < f.length; j++, k++) f[j] = (short) (r.nextGaussian() * 30 + (p[1] > 0 ? 3000 * Math.sin(k * 0.06 + 3 * Math.sin(k * 0.0004)) : 0));
                s.offer(f, f.length, at); at += 0.04;
                if (sync && p[1] == 0 && i == 0) while (Scribe.busy()) Thread.sleep(1); // as in real time: a quick Whisper is done within the pause
            }
        }
        return s;
    }

    static List<double[]> run(Scribe.Engine e, File dir, String name, double[][] plan) throws Exception { return run(e, dir, name, plan, false); }
    static List<double[]> run(Scribe.Engine e, File dir, String name, double[][] plan, boolean sync) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        feed(new Scribe(e, Asr.EITHER, new File(dir, name + ".dred"), "About."), plan, sync).end(done::countDown);
        ok(name + ": finished", done.await(120, TimeUnit.SECONDS));
        return e instanceof Fake ? ((Fake) e).got : null;
    }

    public static void main(String[] a) throws Exception {
        File dir = Files.createTempDirectory("wt").toFile();
        List<double[]> g = run(new Fake(0), dir, "phrases", new double[][]{{2, 0}, {3, 1}, {1, 0}, {2, 1}, {5, 0}, {40, 1}, {2, 0}});
        ok("four stretches (two phrases, a long talk cut in two): " + g.size(), g.size() == 4);
        boolean max = true, loud = true; double sum = 0;
        for (double[] x : g) { max &= x[0] <= 28.01; loud &= x[1] > 500; sum += x[0]; }
        ok("no stretch over 28 s", max);
        ok("no stretch of silence alone", loud);
        ok("all speech given, silence mostly left out: " + Math.round(sum) + " s", sum > 45 && sum < 50);
        double[][] count = new double[20][]; for (int i = 0; i < 20; i += 2) { count[i] = new double[]{0.4, 1}; count[i + 1] = new double[]{0.8, 0}; } // "one... two..." to ten
        List<double[]> cg = run(new Fake(0), dir, "counting", count); double cs = 0; for (double[] x : cg) cs += x[0];
        ok("counting to ten, short words with pauses, is written: " + cg.size() + " stretches, " + Math.round(cs) + " s", cg.size() >= 1 && cs > 8);
        String md = new String(Files.readAllBytes(new File(dir, "phrases.md").toPath()), "UTF-8");
        ok("text saved with the times of the phrases: " + md.replace("\n", "|"), md.contains("[0:01] słowa 1") && md.contains("[0:05] słowa 2") && md.contains("[0:12] słowa 3"));

        Scribe.note = null;
        ok("silence gives Whisper nothing", run(new Fake(0), dir, "silence", new double[][]{{30, 0}}).isEmpty());
        ok("silence: no text file, and a reason", !new File(dir, "silence.md").exists() && Scribe.note != null);

        double[][] talk = new double[60][]; for (int i = 0; i < 60; i++) talk[i] = i % 2 == 0 ? new double[]{1.5, 1} : new double[]{0.8, 0};
        int fast = run(new Fake(0), dir, "fast", talk, true).size(), slow = run(new Fake(2500), dir, "slow", talk).size();
        ok("Whisper keeping up: one stretch per phrase: " + fast, fast == 30);
        ok("Whisper behind: longer stretches, fewer calls: " + slow, slow <= 8);

        ok("TinyASR's words joined, escapes read", Asr.words("[{\"text\":\"Ala,\",\"start\":0.1},{\"text\":\"\\\"ma\\\"\"}][{\"text\":\"kota\\u0105.\"}]").equals("Ala, \"ma\" kotaą."));
        if (a.length >= 2) {
            byte[] w = Files.readAllBytes(new File(a[1]).toPath()); int n = (w.length - 44) / 2;
            short[] pcm = new short[n]; for (int i = 0; i < n; i++) pcm[i] = (short) ((w[44 + 2 * i] & 255) | w[45 + 2 * i] << 8);
            File models = new File(a[0]); Asr.Model m = new Asr.Model(new File(dir, "asr"), nm -> new java.io.FileInputStream(new File(models, nm.substring(4)))); CountDownLatch done = new CountDownLatch(1);
            long t0 = System.nanoTime();
            Scribe s = new Scribe(m, Asr.EITHER, new File(dir, "speech.dred"), "About.");
            short[] f = new short[Scribe.FRAME]; short[] q = new short[Scribe.FRAME];
            for (int i = 0; i < 25; i++) s.offer(q, q.length, i * 0.04); // a second of silence first
            for (int i = 0; i + Scribe.FRAME <= n; i += Scribe.FRAME) { System.arraycopy(pcm, i, f, 0, Scribe.FRAME); s.offer(f, f.length, 1 + i / 16000.0); }
            for (int i = 0; i < 50; i++) s.offer(q, q.length, 1 + n / 16000.0 + i * 0.04);
            s.end(done::countDown); done.await(600, TimeUnit.SECONDS);
            String text = new String(Files.readAllBytes(new File(dir, "speech.md").toPath()), "UTF-8");
            System.out.println("TinyASR on " + new File(a[1]).getName() + " (" + n / 16000 + " s) in " + (System.nanoTime() - t0) / 1_000_000_000 + " s:\n" + text.trim());
            ok("TinyASR wrote the speech, in English", text.toLowerCase().contains("ask not what your country can do for you"));
            ok("the models were unpacked once, with their mark", new File(dir, "asr/bundle").exists() && new File(dir, "asr/pl-cs-sk.tzf").length() > 30_000_000);
        }
        { // stretches a closed app left in the spool are written at the next start, their text added to their recording's text
            File sp = new File(dir, "spool"); Scribe.spool = sp; File lm = new File(dir, "left.md");
            short[] x = new short[16000 * 3]; for (int i = 0; i < x.length; i++) x[i] = (short) (8000 * Math.sin(i * 0.05));
            Scribe.spill(lm.getPath(), 61, Asr.EITHER, x, x.length); Scribe.spill(lm.getPath(), 70, Asr.EITHER, x, x.length);
            Fake e = new Fake(0); Scribe.resume(e);
            for (int i = 0; i < 100 && (Scribe.busy() || sp.list().length > 0); i++) Thread.sleep(50);
            String t = lm.exists() ? new String(Files.readAllBytes(lm.toPath()), "UTF-8") : "";
            ok("left stretches written at the next start: " + e.got.size() + " " + t.replace("\n", "/"), e.got.size() == 2 && sp.list().length == 0 && t.contains("[1:01]") && t.contains("[1:10]"));
        }
        System.out.println(bad == 0 ? "WHISPER TEXT OK" : bad + " WHISPER TEXT FAILURES"); System.exit(bad == 0 ? 0 : 1);
    }
}
