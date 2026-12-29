package pl.dyktafon;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * Whisper for text (2.11): the native side (app/jni/whisperjni.cpp, whisper.cpp 1.9.6, whisperflags.sh) and the model file. The model is
 * not in the app: the owner downloads it once in the browser and adds it with ADD FILE (the app has no internet permission for this).
 * No Android imports, so tests run it on a computer.
 */
final class WhisperLib {
    static final int EITHER = 0, PL = 1, EN = 2;
    /** The model the app downloads (2.15): Whisper large-v3 turbo, 5-bit, 575 MB. On Polish FLEURS sentences 4 % of words wrong, small 20 %. */
    static final String MODEL_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-large-v3-turbo-q5_0.bin";
    private static String lib; private static Throwable fault;

    /** A Whisper model file starts with "lmgg" (the number 0x67676d6c). */
    static boolean isModel(byte[] h) { return h.length >= 4 && h[0] == 'l' && h[1] == 'm' && h[2] == 'g' && h[3] == 'g'; }

    /** The model in use: turbo once it is in (2.15), until then the small one of 2.11 if the phone has it. */
    static File model(File filesDir) { File t = target(filesDir), old = new File(filesDir, "whisper.bin"); return !t.exists() && old.exists() ? old : t; }
    /** Where the turbo model is kept; the small one (whisper.bin) is removed when it is in. */
    static File target(File filesDir) { return new File(filesDir, "whisper-turbo.bin"); }

    /** Loads the library once: the faster one on processors with dot-product and half-float instructions. False if it can't load. */
    static synchronized boolean load() {
        if (lib != null) return true;
        if (fault != null) return false;
        String want = "aarch64".equals(System.getProperty("os.arch")) && fast() ? "wsp82" : "wsp";
        try { System.loadLibrary(want); lib = want; return true; }
        catch (Throwable e) {
            if (want.equals("wsp82")) { try { System.loadLibrary("wsp"); lib = "wsp"; return true; } catch (Throwable e2) { fault = e2; return false; } }
            fault = e; return false;
        }
    }

    private static Model shared;
    /** The one model of the app, opened when first needed. */
    static synchronized Model shared(String path) { if (shared == null || !shared.path.equals(path)) shared = new Model(path); return shared; }

    /** Words.AUTO, PL or EN as Whisper's language choice. */
    static int lang(String l) { return "pl-PL".equals(l) ? PL : "en-US".equals(l) ? EN : EITHER; }

    /** The model's size by its file: base, small or medium. */
    static String size(File m) { long mb = m.length() >> 20; return mb < 120 ? "base" : mb < 400 ? "small" : mb < 530 ? "medium" : "large turbo"; }

    static String why() { return fault == null ? "" : fault.getMessage(); }

    private static boolean fast() {
        try { String s = new String(Files.readAllBytes(Paths.get("/proc/cpuinfo")), StandardCharsets.US_ASCII); return s.contains(" asimddp") && s.contains(" asimdhp"); }
        catch (Exception e) { return false; }
    }

    static native long open(String path);
    static native byte[] run(long h, float[] pcm, int n, int lang, int threads, String prompt);
    static native void close(long h);
    static native String system();

    /** One opened model, shared by all recordings, closed when no text is being written. */
    static final class Model implements Scribe.Engine {
        private final String path; private final int threads; private long h;
        Model(String path) { this.path = path; threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() - 2)); }
        @Override public synchronized String[] run(float[] pcm, int n, int lang, String prompt) {
            if (h == 0) { if (!load()) throw new IllegalStateException("Whisper did not load: " + why()); h = open(path); if (h == 0) throw new IllegalStateException("the Whisper model could not be opened"); }
            byte[] b = WhisperLib.run(h, pcm, n, lang, threads, prompt);
            if (b == null) return null;
            String s = new String(b, StandardCharsets.UTF_8); int t = s.indexOf('\t');
            return new String[]{s.substring(0, t), s.substring(t + 1).trim()};
        }
        @Override public synchronized void close() { if (h != 0) { WhisperLib.close(h); h = 0; } }
    }
}
