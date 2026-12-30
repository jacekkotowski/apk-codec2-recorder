package pl.dyktafon;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Text with TinyASR (2.17; Scribe and Whisper before). While recording, a live session writes the words as they are said (the page shows
 * them, committed words go into name.md at once, so a crash keeps them), and the raw sound goes to a file in files/scribe/. After STOP that
 * file is written again in one pass with the full context (fewer words wrong than live: 9.3 % against 12.4 % in a cafe, PLAN.md), with
 * paragraphs (tinypar) and each word's time in the recording (name.words, for a tap on a word to play from there). MAKE TEXT is the same
 * pass over a recording already made. Sound a closed app left in files/scribe/ is written at the next start. No Android imports.
 */
final class Text {
    /** TinyASR as Asr.Model gives it; tests use a stand-in. Live and file calls may come from two threads at once. */
    interface Engine {
        /** 0: no speech heard yet, PL or EN. */ int detect(float[] x, int n);
        long liveNew(int lang, String title, String words); String livePush(long s, short[] pcm, int n); String liveFinish(long s); void liveFree(long s);
        long fileNew(int lang, String title, String words); String filePush(long f, float[] x, int n); String fileFinish(long f); void fileFree(long f);
    }

    static final int FS = 16000, FRAME = 640;
    private static final int MAX_WAIT = 30 * 60 * 25; // 40 ms pieces waiting for the live session: 30 minutes at most (about 70 MB)
    /** Raw sound waiting for the full pass goes here; the app sets it to its own folder. */
    static volatile File spool = new File(System.getProperty("java.io.tmpdir"), "scribe");
    /** What the text is doing, the words heard last (for the record screen) and a reason when a recording gets no text, for the page. */
    static volatile String state, last, note;
    private static final AtomicInteger open = new AtomicInteger();
    private static final AtomicLong seq = new AtomicLong(System.currentTimeMillis() * 1000);
    /** The full passes, one at a time: after a recording, MAKE TEXT, and what a closed app left. */
    private static final ExecutorService writer = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(null, r, "text", 8 << 20); t.setDaemon(true); return t; });

    /** A recording is being written (live, or its full pass is still to come). */
    static boolean busy() { return open.get() > 0; }

    /** A word hint from a recording's name, when it was given one (not the date the app names it by). */
    static String hint(String name) {
        String n = name.replaceAll("\\.(dred|c2)$", "").replaceAll("_DRED-[a-z]+$", "");
        return n.matches("^(import_)?\\d{4}-\\d\\d-\\d\\d.*") ? "" : n.replace('_', ' ');
    }

    // ---------------------------------------------------------------------------------------------------------------- the full pass

    /** Sound in 40 ms pieces with their times in the recording, into TinyASR's file mode; the words come back with recording times. */
    static final class Pass {
        private final Engine e; private int lang; private final String title, words;
        private long f; private final List<Asr.Word> out = new ArrayList<>();
        private float[] map = new float[1 << 12]; private int frames;      // the recording time of each piece given to TinyASR
        private final List<short[]> wait = new ArrayList<>(); private final List<Double> waitAt = new ArrayList<>(); // before the language is known
        private float[] batch = new float[FS]; private int bn;
        Pass(Engine e, int lang, String title, String words) { this.e = e; this.lang = lang; this.title = title; this.words = words; }

        void push(short[] pcm, double secs) {
            if (f != 0) { give(pcm, secs); return; }
            wait.add(pcm.clone()); waitAt.add(secs);
            if (lang == Asr.EITHER && wait.size() >= 750) decide(); // the language from the first 30 s, as tinylid hears it
            if (lang != Asr.EITHER) start();
        }
        private void decide() { int l = wait.isEmpty() ? 0 : e.detect(floats(wait), wait.size() * FRAME); lang = l != 0 ? l : Asr.PL; }
        private void start() {
            if (lang == Asr.EITHER) decide();
            f = e.fileNew(lang, title, words); if (f == 0) throw new IllegalStateException("TinyASR could not start");
            for (int i = 0; i < wait.size(); i++) give(wait.get(i), waitAt.get(i));
            wait.clear(); waitAt.clear();
        }
        private void give(short[] pcm, double secs) {
            if (frames == map.length) map = java.util.Arrays.copyOf(map, frames * 2);
            map[frames++] = (float) secs;
            for (short v : pcm) batch[bn++] = v / 32768f;
            if (bn == batch.length) { take(e.filePush(f, batch, bn)); bn = 0; }
        }
        private void take(String js) { for (Asr.Word w : Asr.words(js)) out.add(new Asr.Word(w.text, at(w.start), at(w.end))); }
        private double at(double t) { int i = (int) Math.floor(t * FS / FRAME); if (frames == 0) return t; i = Math.max(0, Math.min(frames - 1, i)); return map[i] + (t - i * (double) FRAME / FS); }
        int lang() { return lang; }

        /** The last words: the words of the whole recording, with their times in it. */
        List<Asr.Word> finish() {
            if (f == 0 && wait.isEmpty()) return out;
            if (f == 0) start();
            try { if (bn > 0) take(e.filePush(f, batch, bn)); bn = 0; take(e.fileFinish(f)); }
            finally { e.fileFree(f); f = 0; }
            return out;
        }
    }

    private static float[] floats(List<short[]> fs) {
        float[] x = new float[fs.size() * FRAME]; int k = 0;
        for (short[] p : fs) for (short v : p) x[k++] = v / 32768f;
        return x;
    }

    /** The text files of a recording from its words: name.md (paragraphs, each with its time) and name.words. False if there were none. */
    static boolean save(File recording, String about, List<Asr.Word> w) {
        if (Transcript.wordCount(w) == 0) return false;
        try {
            write(Transcript.of(recording), Transcript.markdown(recording.getName().replaceAll("\\.dred$", ""), about, w));
            write(Transcript.wordsOf(recording), Transcript.wordsJson(w));
            return true;
        } catch (IOException ex) { note = "The text could not be saved: " + ex.getMessage(); return false; }
    }
    private static void write(File f, String s) throws IOException { try (OutputStream o = new FileOutputStream(f)) { o.write(s.getBytes(StandardCharsets.UTF_8)); } }

    // ------------------------------------------------------------------------------------------------------------ while recording

    private final Engine e; private final int lang; private final File rec; private final String about, words;
    private final LinkedBlockingQueue<Object> q = new LinkedBlockingQueue<>();
    private static final Object END = new Object();
    private volatile Runnable then; private volatile boolean ended, dropped;
    private final File raw, meta;

    Text(Engine e, int lang, File recording, String about, String words) {
        this.e = e; this.lang = lang; rec = recording; this.about = about; this.words = words == null ? "" : words;
        open.incrementAndGet(); last = null; note = null; state = "TinyASR is starting";
        spool.mkdirs(); long id = seq.incrementAndGet(); raw = new File(spool, id + ".snd"); meta = new File(spool, id + ".txm");
        Thread t = new Thread(null, this::live, "text-live", 8 << 20); t.setDaemon(true); t.start();
    }

    /** A 40 ms piece of the raw microphone, begun secs into the recording. Never waits. */
    void offer(short[] pcm, int n, double secs) {
        if (ended || n != FRAME) return;
        if (q.size() >= MAX_WAIT) { dropped = true; return; }
        q.add(new Object[]{pcm.clone(), secs});
    }

    /** The recording has ended: the live words are finished, then the full pass writes the text; then runs after it. */
    void end(Runnable then) { if (ended) return; ended = true; this.then = then; q.add(END); }

    private void live() {
        long s = 0; float[] map = new float[1 << 12]; int frames = 0; int l = lang;
        List<Asr.Word> done = new ArrayList<>(); List<short[]> wait = new ArrayList<>(); List<Double> waitAt = new ArrayList<>();
        int sinceSave = 0;
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(raw), 1 << 16))) {
            writeMeta(lang);
            while (true) {
                Object o = q.take();
                if (o == END) break;
                short[] pcm = (short[]) ((Object[]) o)[0]; double secs = (Double) ((Object[]) o)[1];
                out.writeFloat((float) secs); for (short v : pcm) out.writeShort(v);
                try {
                    if (s == 0) {
                        wait.add(pcm); waitAt.add(secs);
                        if (l == Asr.EITHER && wait.size() >= 125 && wait.size() % 25 == 0) { int d = e.detect(floats(wait), wait.size() * FRAME); if (d != 0) l = d; }
                        if (l == Asr.EITHER && wait.size() > 750) { wait.subList(0, 250).clear(); waitAt.subList(0, 250).clear(); }
                        if (l == Asr.EITHER) { state = "TinyASR is listening"; continue; }
                        s = e.liveNew(l, "", words); if (s == 0) throw new IllegalStateException("TinyASR could not start");
                        state = "TinyASR is writing (" + (l == Asr.EN ? "English" : "Polish") + ")";
                        for (int i = 0; i < wait.size(); i++) {
                            if (frames == map.length) map = java.util.Arrays.copyOf(map, frames * 2);
                            map[frames++] = waitAt.get(i).floatValue();
                            sinceSave += heard(e.livePush(s, wait.get(i), FRAME), done, map, frames);
                        }
                        wait.clear(); waitAt.clear(); continue;
                    }
                    if (frames == map.length) map = java.util.Arrays.copyOf(map, frames * 2);
                    map[frames++] = (float) secs;
                    sinceSave += heard(e.livePush(s, pcm, FRAME), done, map, frames);
                    if (sinceSave > 0) { save(rec, about, done); sinceSave = 0; }
                } catch (RuntimeException ex) { if (s != 0) { e.liveFree(s); s = 0; } l = Asr.PL; state = "TinyASR stopped: " + ex.getMessage(); }
            }
            if (s != 0) { heard(e.liveFinish(s), done, map, frames); e.liveFree(s); s = 0; save(rec, about, done); }
        } catch (Exception ex) { state = "TinyASR stopped: " + ex.getMessage(); }
        if (dropped) note = "The phone fell behind with the text, so part of it was left out while recording; the text after STOP has all of it.";
        writer.execute(() -> { try { full(e, raw, meta, rec, about, lang, words); } finally { finish(); } }); // the language found again, from 30 s
    }

    /** Takes a live session's events: committed words are kept (with recording times), the rest shown. How many words were committed. */
    private static int heard(String js, List<Asr.Word> done, float[] map, int frames) {
        if (js == null) return 0;
        List<Asr.Word>[] ev = Asr.events(js);
        for (Asr.Word w : ev[0]) done.add(new Asr.Word(w.text, at(w.start, map, frames), at(w.end, map, frames)));
        StringBuilder t = new StringBuilder(); int from = Math.max(0, done.size() - 14);
        for (int i = from; i < done.size(); i++) if (!done.get(i).text.trim().isEmpty()) t.append(done.get(i).text).append(' ');
        for (Asr.Word w : ev[1]) if (!w.text.trim().isEmpty()) t.append(w.text).append(' ');
        String s = t.toString().trim(); if (!s.isEmpty()) last = s;
        return ev[0].size();
    }
    private static double at(double t, float[] map, int frames) { int i = (int) Math.floor(t * FS / FRAME); if (frames == 0) return t; i = Math.max(0, Math.min(frames - 1, i)); return map[i] + (t - i * (double) FRAME / FS); }

    private void writeMeta(int l) throws IOException {
        try (DataOutputStream o = new DataOutputStream(new FileOutputStream(meta))) { o.writeUTF(rec.getPath()); o.writeUTF(about); o.writeUTF(words); o.writeInt(l); }
    }

    /** The full pass over a sound file of the spool; the file and its note are removed after. */
    private static void full(Engine e, File raw, File meta, File rec, String about, int lang, String words) {
        state = "TinyASR is writing the whole text";
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(raw), 1 << 16))) {
            Pass p = new Pass(e, lang, "", words); short[] pcm = new short[FRAME];
            while (true) {
                double secs; try { secs = in.readFloat(); } catch (EOFException x) { break; }
                try { for (int i = 0; i < FRAME; i++) pcm[i] = in.readShort(); } catch (EOFException x) { break; }
                p.push(pcm, secs);
            }
            List<Asr.Word> w = p.finish();
            if (save(rec, about, w)) { last = tail(w); state = "TinyASR wrote the text"; }
            else if (!Transcript.of(rec).exists()) { note = "No words were heard, so this recording has no text."; state = "no words were heard"; }
        } catch (Throwable ex) { state = "TinyASR stopped: " + ex.getMessage(); note = "TinyASR failed: " + ex.getMessage(); }
        finally { raw.delete(); meta.delete(); }
    }

    private void finish() { open.decrementAndGet(); Runnable r = then; if (r != null) r.run(); }

    private static String tail(List<Asr.Word> w) {
        StringBuilder t = new StringBuilder();
        for (int i = Math.max(0, w.size() - 14); i < w.size(); i++) if (!w.get(i).text.trim().isEmpty()) t.append(w.get(i).text).append(' ');
        return t.toString().trim();
    }

    /** Sound a closed app left in the spool: written now, in full. Whisper's leftovers of 2.11.4 to 2.16 (.pcm) are dropped. */
    static void resume(Engine e) {
        File[] old = spool.listFiles((d, n) -> n.endsWith(".pcm")); if (old != null) for (File f : old) f.delete();
        File[] ms = spool.listFiles((d, n) -> n.endsWith(".txm"));
        if (ms == null) return;
        for (File m : ms) {
            File raw = new File(m.getPath().replaceAll("\\.txm$", ".snd"));
            try (DataInputStream in = new DataInputStream(new FileInputStream(m))) {
                File rec = new File(in.readUTF()); String about = in.readUTF(), words = in.readUTF(); int lang = in.readInt();
                if (!raw.exists() || !rec.exists()) { m.delete(); raw.delete(); continue; }
                open.incrementAndGet();
                writer.execute(() -> { try { full(e, raw, m, rec, about, lang, words); } finally { open.decrementAndGet(); } });
            } catch (Exception ex) { m.delete(); raw.delete(); }
        }
    }
}
