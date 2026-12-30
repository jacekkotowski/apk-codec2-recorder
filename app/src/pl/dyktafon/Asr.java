package pl.dyktafon;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * TinyASR for text (2.16, in place of Whisper; 2.17 live text, paragraphs, word times, word hints): the native side (app/jni/asrjni.c,
 * third_party/tinyasr-c2e03f2, asrflags.sh) and its model files, which come in the APK (assets/asr/*.gz, about 70 MB) and are unpacked
 * into files/asr/ when first needed. Polish model pl-cs-sk, English model en-es-it-pt, tinylid chooses between them, tinypar makes
 * paragraphs. Measured on Polish FLEURS sentences: as good as Whisper turbo, about 90 times faster (PLAN.md "TinyASR"). No Android imports,
 * so tests run it on a computer.
 */
final class Asr {
    static final int EITHER = 0, PL = 1, EN = 2;
    static final String NAME = "TinyASR";
    /** The model files, as in assets/asr/ without .gz. The bundle name changes when they do, so a phone unpacks them again. */
    static final String[] FILES = {"pl-cs-sk.tzf", "en-es-it-pt.tzf", "silero_vad.onnx", "tinylid.bin", "tinypar.tpar"};
    static final String BUNDLE = "tinyasr-c2e03f2-par";
    /** Opens an asset of the APK, such as "asr/pl-cs-sk.tzf.gz". */
    interface Assets { InputStream open(String name) throws IOException; }

    private static boolean loaded; private static Throwable fault;
    static synchronized boolean load() {
        if (loaded) return true;
        if (fault != null) return false;
        try { System.loadLibrary("asr"); loaded = true; return true; } catch (Throwable e) { fault = e; return false; }
    }
    static String why() { return fault == null ? "" : fault.getMessage(); }

    /** Words.AUTO, PL or EN as the language choice. */
    static int lang(String l) { return "pl-PL".equals(l) ? PL : "en-US".equals(l) ? EN : EITHER; }

    /** Whisper's model files of 2.11 to 2.15, removed to give the phone its space back (575 MB for turbo). */
    static void dropWhisper(File filesDir) { for (String n : new String[]{"whisper-turbo.bin", "whisper.bin", "whisper.part"}) new File(filesDir, n).delete(); }

    /** Unpacks the models into dir unless this bundle is there already. */
    static synchronized void unpack(File dir, Assets a) throws IOException {
        File mark = new File(dir, "bundle");
        if (mark.exists() && BUNDLE.equals(new String(java.nio.file.Files.readAllBytes(mark.toPath()), StandardCharsets.UTF_8).trim())) return;
        dir.mkdirs(); mark.delete();
        byte[] buf = new byte[1 << 16];
        for (String f : FILES) {
            File part = new File(dir, f + ".part"), to = new File(dir, f);
            try (InputStream in = new GZIPInputStream(new BufferedInputStream(a.open("asr/" + f + ".gz"), 1 << 16)); OutputStream o = new FileOutputStream(part)) {
                for (int k; (k = in.read(buf)) > 0; ) o.write(buf, 0, k);
            }
            if (!part.renameTo(to)) throw new IOException("could not keep " + f);
        }
        try (OutputStream o = new FileOutputStream(mark)) { o.write(BUNDLE.getBytes(StandardCharsets.UTF_8)); }
    }

    private static Model shared;
    /** The one model set of the app, unpacked and opened when first needed (on a text thread, never the screen's). */
    static synchronized Model shared(File dir, Assets a) { if (shared == null) shared = new Model(dir, a); return shared; }

    static native long open(String pl, String en, String vad, String lid, String para);
    static native int detect(long h, float[] x, int n);
    static native long liveNew(long h, int lang, String title, String words);
    static native byte[] livePush(long s, short[] pcm, int n);
    static native byte[] liveFinish(long s);
    static native void liveFree(long s);
    static native long fileNew(long h, int lang, String title, String words);
    static native byte[] filePush(long f, float[] x, int n);
    static native byte[] fileFinish(long f);
    static native void fileFree(long f);
    static native void close(long h);

    /** One word as tinyasr gives it: its text ("\n\n" for a new paragraph, "\n" for a new line) and where it starts and ends, in seconds. */
    static final class Word { final String text; final double start, end; Word(String t, double s, double e) { text = t; start = s; end = e; } }

    /** The words of tinyasr's JSON: a file's arrays ([{"text":..,"start":..,"end":..}, ...][...]) or a live event's "words". */
    static List<Word> words(String js) {
        List<Word> out = new ArrayList<>(); if (js == null) return out;
        for (int i = js.indexOf("{\"text\":"); i >= 0; i = js.indexOf("{\"text\":", i + 1)) {
            int[] at = {i + 8}; String t = string(js, at);
            out.add(new Word(t, number(js, js.indexOf("\"start\":", at[0]) + 8), number(js, js.indexOf("\"end\":", at[0]) + 6)));
        }
        return out;
    }
    /** A live session's events, split: committed words (final) and the words not final yet. */
    static List<Word>[] events(String js) {
        @SuppressWarnings("unchecked") List<Word>[] r = new List[]{new ArrayList<>(), new ArrayList<>()};
        if (js == null) return r;
        for (int i = js.indexOf("{\"type\":"); i >= 0; ) {
            int next = js.indexOf("{\"type\":", i + 1); String ev = js.substring(i, next < 0 ? js.length() : next);
            if (ev.startsWith("{\"type\":\"commit\"") || ev.startsWith("{\"type\":\"replace\"")) r[0].addAll(words(ev));
            else if (ev.startsWith("{\"type\":\"partial\"")) { r[1].clear(); r[1].addAll(words(ev)); }
            i = next;
        }
        return r;
    }
    private static String string(String js, int[] at) {
        int i = at[0]; StringBuilder w = new StringBuilder();
        if (i < js.length() && js.charAt(i) == '"') i++;
        for (; i < js.length() && js.charAt(i) != '"'; i++) {
            char c = js.charAt(i);
            if (c == '\\' && i + 1 < js.length()) {
                char d = js.charAt(++i);
                if (d == 'u' && i + 4 < js.length()) { w.append((char) Integer.parseInt(js.substring(i + 1, i + 5), 16)); i += 4; }
                else w.append(d == 'n' ? '\n' : d == 't' ? ' ' : d == 'r' ? ' ' : d);
            } else w.append(c);
        }
        at[0] = i + 1; return w.toString();
    }
    private static double number(String js, int i) {
        if (i < 8) return 0; int j = i; while (j < js.length() && "+-.0123456789eE".indexOf(js.charAt(j)) >= 0) j++;
        try { return Double.parseDouble(js.substring(i, j)); } catch (Exception e) { return 0; }
    }

    private static String utf8(byte[] b) { return b == null ? null : new String(b, StandardCharsets.UTF_8); }

    /** Both models, tinylid and tinypar, shared by all recordings; opened on first use, never closed (the app keeps them for the next text). */
    static final class Model implements Text.Engine {
        private final File dir; private final Assets a; private volatile long h;
        Model(File dir, Assets a) { this.dir = dir; this.a = a; }
        private synchronized long h() {
            if (h == 0) {
                if (!load()) throw new IllegalStateException("TinyASR did not load: " + why());
                try { unpack(dir, a); } catch (IOException e) { throw new IllegalStateException("the TinyASR models could not be unpacked: " + e.getMessage()); }
                h = open(path(0), path(1), path(2), path(3), path(4));
                if (h == 0) throw new IllegalStateException("the TinyASR models could not be opened");
            }
            return h;
        }
        private String path(int i) { return new File(dir, FILES[i]).getPath(); }
        @Override public int detect(float[] x, int n) { return Asr.detect(h(), x, n); }
        @Override public long liveNew(int lang, String title, String words) { return Asr.liveNew(h(), lang, title, words); }
        @Override public String livePush(long s, short[] pcm, int n) { return utf8(Asr.livePush(s, pcm, n)); }
        @Override public String liveFinish(long s) { return utf8(Asr.liveFinish(s)); }
        @Override public void liveFree(long s) { Asr.liveFree(s); }
        @Override public long fileNew(int lang, String title, String words) { return Asr.fileNew(h(), lang, title, words); }
        @Override public String filePush(long f, float[] x, int n) { return utf8(Asr.filePush(f, x, n)); }
        @Override public String fileFinish(long f) { return utf8(Asr.fileFinish(f)); }
        @Override public void fileFree(long f) { Asr.fileFree(f); }
    }
}
