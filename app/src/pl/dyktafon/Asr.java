package pl.dyktafon;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

/**
 * TinyASR for text (2.16, in place of Whisper): the native side (app/jni/asrjni.c, third_party/tinyasr-c2e03f2, asrflags.sh) and its four
 * model files, which come in the APK (assets/asr/*.gz, about 70 MB) and are unpacked into files/asr/ when first needed. Polish model
 * pl-cs-sk, English model en-es-it-pt, tinylid chooses between them. Measured on Polish FLEURS sentences: as good as Whisper turbo,
 * about 90 times faster (PLAN.md "TinyASR"). No Android imports, so tests run it on a computer.
 */
final class Asr {
    static final int EITHER = 0, PL = 1, EN = 2;
    static final String NAME = "TinyASR";
    /** The model files, as in assets/asr/ without .gz. The bundle name changes when they do, so a phone unpacks them again. */
    static final String[] FILES = {"pl-cs-sk.tzf", "en-es-it-pt.tzf", "silero_vad.onnx", "tinylid.bin"};
    static final String BUNDLE = "tinyasr-c2e03f2";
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
    /** The one model set of the app, unpacked and opened when first needed (on Scribe's thread, never the screen's). */
    static synchronized Model shared(File dir, Assets a) { if (shared == null) shared = new Model(dir, a); return shared; }

    static native long open(String pl, String en, String vad, String lid);
    static native byte[] run(long h, float[] pcm, int n, int lang);
    static native void close(long h);

    /** The words of tinyasr's JSON arrays ([{"text":"Ala,","start":..}, ...]) joined with spaces. */
    static String words(String js) {
        StringBuilder out = new StringBuilder(); String key = "\"text\":\"";
        for (int i = js.indexOf(key); i >= 0; i = js.indexOf(key, i)) {
            i += key.length(); StringBuilder w = new StringBuilder();
            for (; i < js.length() && js.charAt(i) != '"'; i++) {
                char c = js.charAt(i);
                if (c == '\\' && i + 1 < js.length()) {
                    char d = js.charAt(++i);
                    if (d == 'u' && i + 4 < js.length()) { w.append((char) Integer.parseInt(js.substring(i + 1, i + 5), 16)); i += 4; }
                    else w.append(d == 'n' ? ' ' : d == 't' ? ' ' : d);
                } else w.append(c);
            }
            if (w.length() > 0) { if (out.length() > 0) out.append(' '); out.append(w); }
        }
        return out.toString();
    }

    /** Both models and tinylid, shared by all recordings, closed when no text is being written. */
    static final class Model implements Scribe.Engine {
        private final File dir; private final Assets a; private long h;
        Model(File dir, Assets a) { this.dir = dir; this.a = a; }
        @Override public synchronized String[] run(float[] pcm, int n, int lang, String prompt) {
            if (h == 0) {
                if (!load()) throw new IllegalStateException("TinyASR did not load: " + why());
                try { unpack(dir, a); } catch (IOException e) { throw new IllegalStateException("the TinyASR models could not be unpacked: " + e.getMessage()); }
                h = open(new File(dir, FILES[0]).getPath(), new File(dir, FILES[1]).getPath(), new File(dir, FILES[2]).getPath(), new File(dir, FILES[3]).getPath());
                if (h == 0) throw new IllegalStateException("the TinyASR models could not be opened");
            }
            byte[] b = Asr.run(h, pcm, n, lang);
            if (b == null) return null;
            String s = new String(b, StandardCharsets.UTF_8); int t = s.indexOf('\t');
            return new String[]{s.substring(0, t), words(s.substring(t + 1))};
        }
        @Override public synchronized void close() { if (h != 0) { Asr.close(h); h = 0; } }
    }
}
