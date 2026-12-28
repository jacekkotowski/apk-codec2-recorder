package pl.dyktafon;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Text with Whisper (2.11), while recording or afterwards. Raw 16 kHz sound comes in 40 ms pieces; it is cut at pauses into stretches,
 * and one background thread writes each stretch as text while recording goes on. While Whisper keeps up, a stretch ends at the first pause
 * after speech, so text comes a few seconds after it was said; while it is behind, stretches grow to 20-28 s, which costs less per second of
 * sound, and the rest is written after the recording ends. Sound without speech is never given to Whisper (it makes up words in silence).
 * The text goes into the Transcript beside the recording after each stretch, so a crash keeps what was written. No Android imports.
 */
final class Scribe {
    interface Engine { /** {"pl" or "en", text}, or null. */ String[] run(float[] pcm, int n, int lang, String prompt); void close(); }

    static final int FS = 16000, FRAME = 640;
    private static final int MAX = 28 * FS, BUSY_LEN = 20 * FS, LEAD = 8; // 28 s at most; 20 s when behind; 0.32 s kept before speech
    private static final int PAUSE = 15, END_PAUSE = 75, KEEP_QUIET = 38, MIN_SPEECH = 15; // in 40 ms frames: 0.6 s, 3 s, 1.5 s, 0.6 s
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(null, r, "scribe", 8 << 20); t.setDaemon(true); return t; });
    private static final AtomicLong waiting = new AtomicLong(); // samples handed over and not yet written
    private static final AtomicInteger open = new AtomicInteger();
    /** What Whisper is doing, the last words it wrote, and a reason when a recording gets no text, for the page. */
    static volatile String state, last, note;

    private final Engine engine; private final int lang; private final Transcript t; private final File file;
    private final short[] buf = new short[MAX + FRAME]; private final float[] db = new float[MAX / FRAME + 2];
    private int len, frames, speech, quiet, heard; private double start, floor = -1;
    private final short[][] lead = new short[LEAD][FRAME]; private int leadW, leadN;
    private String promptPl = "", promptEn = "";
    private volatile boolean ended;

    Scribe(Engine engine, int lang, File recording, String about) {
        this.engine = engine; this.lang = lang; file = Transcript.of(recording);
        t = new Transcript(recording.getName().replaceAll("\\.dred$", ""), about);
        open.incrementAndGet(); last = null; note = null; state = "Whisper is starting";
    }

    /** Seconds of sound handed to Whisper and not yet written, over all recordings. */
    static double behind() { return waiting.get() / (double) FS; }
    static boolean busy() { return waiting.get() > 0; }

    /** One piece of raw sound (FRAME samples, or fewer at the end), begun secs into the recording. From the recording thread; never waits. */
    void offer(short[] pcm, int n, double secs) {
        if (ended || n <= 0) return;
        double e = 0; for (int i = 0; i < n; i++) e += (double) pcm[i] * pcm[i];
        float d = (float) (10 * Math.log10(e / n + 1));
        // The noise level: starts as a quiet room (so speech at the very start counts), drops fast, rises 2 dB a second for the first 10 s
        // and 0.5 dB a second after; speech has short gaps that pull it back down.
        if (floor < 0) floor = Math.min(d, 30);
        if (d < floor) floor += (d - floor) * 0.3; else floor += heard++ < 250 ? 0.08 : 0.02;
        floor = Math.max(floor, 20);
        boolean voice = d > floor + 10 && d > 35;
        if (len == 0 && !voice) { System.arraycopy(pcm, 0, lead[leadW], 0, Math.min(n, FRAME)); leadW = (leadW + 1) % LEAD; if (leadN < LEAD) leadN++; return; }
        if (len == 0) { // speech starts: keep the moment before it
            start = secs - leadN * FRAME / (double) FS; frames = 0; speech = 0; quiet = 0;
            for (int k = 0; k < leadN; k++) { short[] f = lead[(leadW - leadN + k + LEAD) % LEAD]; System.arraycopy(f, 0, buf, len, FRAME); len += FRAME; db[frames++] = 0; }
            leadN = 0;
        }
        if (voice) { speech++; quiet = 0; } else quiet++;
        if (voice || quiet <= KEEP_QUIET) { System.arraycopy(pcm, 0, buf, len, n); len += n; db[frames++] = voice ? d : 0; } // long quiet is not kept
        boolean behind = busy();
        if (len >= MAX) cutQuietest();
        else if (quiet >= END_PAUSE || quiet >= PAUSE && (!behind || len >= BUSY_LEN)) cut(len);
    }

    /** The stretch is full in the middle of speech: cut at the quietest moment of its last 4 s and carry the rest over. */
    private void cutQuietest() {
        int best = frames - 1; float low = Float.MAX_VALUE;
        for (int k = Math.max(LEAD, frames - 100); k < frames; k++) if (db[k] < low) { low = db[k]; best = k; }
        int at = Math.min(len, best * FRAME); double from = start + at / (double) FS;
        short[] rest = java.util.Arrays.copyOfRange(buf, at, len);
        cut(at);
        if (rest.length > 0) { System.arraycopy(rest, 0, buf, 0, rest.length); len = rest.length; frames = (rest.length + FRAME - 1) / FRAME; java.util.Arrays.fill(db, 0, frames, 1); speech = frames; quiet = 0; start = from; }
    }

    private void cut(int n) {
        int keep = Math.min(n, len - Math.max(0, Math.min(quiet, KEEP_QUIET) - 8) * FRAME); // trailing quiet (as kept) down to 0.32 s
        if (speech >= MIN_SPEECH && keep > 0) {
            float[] f = new float[keep]; for (int i = 0; i < keep; i++) f[i] = buf[i] / 32768f;
            final double at = start;
            waiting.addAndGet(keep);
            worker.execute(() -> write(f, at));
        }
        len = 0; frames = 0; speech = 0; quiet = 0;
    }

    private void write(float[] f, double at) {
        try {
            double b = behind();
            state = b > 3 ? "Whisper is writing text, " + Transcript.time(b) + " of sound waiting" : "Whisper is writing text";
            String[] r = engine.run(f, f.length, lang, lang == WhisperLib.EN ? promptEn : lang == WhisperLib.PL ? promptPl : null);
            String text = r == null ? null : clean(r[1]);
            if (text != null) {
                t.add(at, text); last = text; save();
                String p = tail(text); if ("en".equals(r[0])) promptEn = p; else promptPl = p;
                state = "Whisper wrote text (" + ("en".equals(r[0]) ? "English" : "Polish") + ")";
            } else state = "Whisper is listening";
        } catch (Throwable e) { state = "Whisper stopped: " + e.getMessage(); note = "Whisper failed: " + e.getMessage(); }
        finally { waiting.addAndGet(-f.length); }
    }

    /** The recording has ended: the last stretch is written, then the text is saved and the model closed if nothing else needs it. */
    void end(Runnable then) {
        if (ended) return;
        if (len > 0) cut(len);
        ended = true;
        worker.execute(() -> {
            if (t.parts() == 0 && note == null) note = "No words were heard, so this recording has no text.";
            save();
            state = t.parts() > 0 ? "Whisper wrote the text" : "no words were heard";
            if (open.decrementAndGet() == 0) engine.close();
            if (then != null) then.run();
        });
    }

    boolean ended() { return ended; }
    int parts() { return t.parts(); }

    /** Leaves out what Whisper writes for non-speech: [music], (applause), subtitle credits, a lone "...". Null if nothing is left. */
    static String clean(String s) {
        if (s == null) return null;
        String x = s.replaceAll("\\[[^\\]]*\\]|\\([^)]*\\)|\\*[^*]*\\*|♪", " ").replaceAll("\\s+", " ").trim();
        String l = x.toLowerCase(java.util.Locale.ROOT);
        if (l.contains("amara.org") || l.contains("napisy") && (l.contains("wykonan") || l.contains("stworzon") || l.contains("przygotowa")) || l.startsWith("subtitles by") || l.contains("thanks for watching") || l.contains("thank you for watching")) return null;
        return x.replaceAll("[\\p{P}\\s]", "").isEmpty() ? null : x;
    }

    /** The end of the last text, given to Whisper as what came before, so names and spelling stay the same. */
    private static String tail(String s) { return s.length() <= 200 ? s : s.substring(s.length() - 200).replaceFirst("^\\S*\\s", ""); }

    private void save() {
        if (t.parts() == 0) return;
        try (FileOutputStream o = new FileOutputStream(file)) { o.write(t.markdown().getBytes(StandardCharsets.UTF_8)); }
        catch (Exception e) { note = "The text could not be saved: " + e.getMessage(); }
    }
}
