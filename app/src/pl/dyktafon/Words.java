package pl.dyktafon;

import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Text while recording (2.10): the phone's own offline speech recognizer hears the raw microphone sound through a pipe, as one segmented
 * session; each part it gives goes into the Transcript beside the recording. Only the on-device recognizer is used, so the sound never leaves
 * the phone. A recognizer that ends while recording goes on is started again (at once, or later and later after a fault, at most a minute apart,
 * up to 30 times in a row). Polish, English, or either (Android 14+ lets the recognizer pick and switch). Same approach as Little Kanban's
 * voice notes (its docs/speech.md). Not tested on a phone. Methods are called on the main thread except offer() and position().
 */
final class Words {
    static final String OFF = "off", AUTO = "auto", PL = "pl-PL", EN = "en-US";
    private static final int CHUNK_MS = Recorder.CHUNK * 1000 / Dred.FS;

    private final Context c; private final String lang; private final File file; private final Transcript t;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinkedBlockingQueue<byte[]> sound = new LinkedBlockingQueue<>(60_000 / CHUNK_MS); // a minute, so a slow recognizer never holds up the microphone
    private volatile boolean recording = true;
    private volatile double pos;          // seconds into the recording, from the recording thread
    private volatile int session;
    private SpeechRecognizer rec; private ParcelFileDescriptor[] pipe;
    private double partFrom;              // where the part now being heard began
    private long sessionStart; private boolean heard, gaveUp; private int fails; private String heardLang;
    private boolean done;
    /** The last words heard, for the page; a reason when there will be no text; what the recognizer is doing now (2.10.1: shown while recording). */
    static volatile String last, note, state;

    /** lang: AUTO, PL or EN. The recognizer is started at once; call end() when the recording ends. */
    Words(Context c, String lang, File recording, String when) {
        this.c = c.getApplicationContext(); this.lang = lang; file = Transcript.of(recording);
        t = new Transcript(recording.getName().replaceAll("\\.dred$", ""), "Recorded " + when + ". Text by the phone's own speech recognizer, offline (" + name(lang) + "); times are where each part began, roughly.");
        last = null; note = null; state = "starting the phone's speech recognizer";
        start();
    }

    static String name(String lang) { return PL.equals(lang) ? "Polish" : EN.equals(lang) ? "English" : "Polish or English"; }

    /** Why this phone can't give text, or null if it can (the on-device recognizer and Android 13 for the pipe). */
    static String cannot(Context c) {
        if (Build.VERSION.SDK_INT < 33) return "Text needs Android 13 or newer.";
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) return "This phone has no offline speech recognizer, so recordings get no text.";
        return null;
    }

    /** From the recording thread: one chunk of raw microphone sound, and where the recording is now. Dropped if a minute is already waiting. */
    void offer(short[] pcm, int n, double secs) {
        pos = secs;
        byte[] b = new byte[2 * n];
        for (int i = 0; i < n; i++) { b[2 * i] = (byte) pcm[i]; b[2 * i + 1] = (byte) (pcm[i] >> 8); }
        sound.offer(b);
    }

    /** The recording has ended: the recognizer gets the rest of the sound and gives its last words (waited for at most 10 s). */
    void end() {
        recording = false;
        main.postDelayed(this::finish, 10_000);
    }

    private void start() {
        try {
            rec = SpeechRecognizer.createOnDeviceSpeechRecognizer(c);
            pipe = ParcelFileDescriptor.createPipe();
            final int my = ++session; final ParcelFileDescriptor in = pipe[1];
            heard = false; sessionStart = android.os.SystemClock.elapsedRealtime(); partFrom = pos;
            rec.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle b) { if (my == session) state = "listening" + (heardLang == null ? "" : " (" + heardLang + ")"); }
                @Override public void onBeginningOfSpeech() { if (my == session) state = "hearing speech" + (heardLang == null ? "" : " (" + heardLang + ")"); }
                @Override public void onLanguageDetection(Bundle b) { String l = b == null ? null : b.getString(SpeechRecognizer.DETECTED_LANGUAGE); if (my == session && l != null) heardLang = l.toLowerCase(java.util.Locale.US).startsWith("pl") ? "Polish" : l.toLowerCase(java.util.Locale.US).startsWith("en") ? "English" : l; }
                @Override public void onRmsChanged(float v) {}
                @Override public void onBufferReceived(byte[] b) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onPartialResults(Bundle b) {}
                @Override public void onEvent(int e, Bundle b) {}
                @Override public void onSegmentResults(Bundle b) { if (my == session) add(b); }
                @Override public void onEndOfSegmentedSession() { if (my == session) ended(true); }
                @Override public void onResults(Bundle b) { if (my == session) { add(b); ended(true); } }
                @Override public void onError(int e) {
                    if (my != session) return;
                    if (e != SpeechRecognizer.ERROR_NO_MATCH && e != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) state = "the recognizer stopped: " + error(e) + "; starting it again";
                    if (e == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || e == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) { download(); gaveUp = true; }
                    else if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { note = "The speech recognizer may not listen."; gaveUp = true; }
                    ended(e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT);
                }
            });
            rec.startListening(intent(lang).putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Dred.FS)
                    .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE));
            new Thread(() -> feed(in, my), "words").start();
        } catch (Throwable e) { note = "The speech recognizer did not start."; state = "the speech recognizer did not start: " + e.getMessage(); gaveUp = true; close(); finish(); }
    }

    /** The language extras: one language, or Polish first with the recognizer allowed to find and switch to English (Android 14+). */
    static Intent intent(String lang) {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, EN.equals(lang) ? EN : PL);
        if (AUTO.equals(lang) && Build.VERSION.SDK_INT >= 34) {
            ArrayList<String> both = new ArrayList<>(Arrays.asList(PL, EN));
            i.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true).putExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, both)
             .putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED).putExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, both);
        }
        return i;
    }

    /** An error of the recognizer in words, with its number, for the line under the clock. */
    static String error(int e) {
        String[] n = {"", "network timeout", "network", "audio", "server", "client", "speech timeout", "no match", "busy", "no permission", "too many requests", "server disconnected", "language not supported", "language not on the phone", "cannot check languages", "cannot follow the download"};
        return "error " + e + (e > 0 && e < n.length ? " (" + n[e] + ")" : "");
    }

    /** A language is not on the phone: ask for it (both for Automatic), once; later recordings get text when it is in. */
    private void download() {
        note = name(lang) + " speech is not on the phone yet; it is being downloaded. This recording gets no text."; state = "downloading " + name(lang) + " speech";
        try {
            SpeechRecognizer d = SpeechRecognizer.createOnDeviceSpeechRecognizer(c);
            for (String l : AUTO.equals(lang) ? new String[]{PL, EN} : new String[]{lang}) d.triggerModelDownload(intent(l));
            main.postDelayed(d::destroy, 5000);
        } catch (Throwable ignored) {}
    }

    /** Hands the sound to one recognizer until the recording ends, the recognizer stops listening or another takes its place. */
    private void feed(ParcelFileDescriptor in, int my) {
        try (OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(in)) {
            while (my == session) {
                byte[] b = sound.poll(CHUNK_MS, TimeUnit.MILLISECONDS);
                if (b != null) o.write(b);
                else if (!recording) break; // all handed over: closing the pipe asks for the last words
            }
        } catch (Exception e) { /* it stopped listening early; ended() decides what follows */ }
    }

    private void add(Bundle b) {
        ArrayList<String> r = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (r == null || r.isEmpty() || r.get(0) == null || r.get(0).trim().isEmpty()) { partFrom = pos; return; }
        heard = true; fails = 0;
        t.add(partFrom, r.get(0)); partFrom = pos; last = r.get(0).trim();
        save();
    }

    private void ended(boolean well) {
        if (done) return;
        close();
        boolean more = recording || sound.size() * CHUNK_MS > 1000;
        if (!more || gaveUp || fails >= 30) { if (recording && !gaveUp) state = "the recognizer gave up after 30 tries"; finish(); return; }
        if (well && (heard || android.os.SystemClock.elapsedRealtime() - sessionStart > 2000)) start();
        else main.postDelayed(() -> { if (!done && rec == null) start(); }, Math.min(60_000, 500L << Math.min(++fails, 7)));
    }

    private void close() {
        session++;
        if (rec != null) { try { rec.destroy(); } catch (Throwable ignored) {} rec = null; }
        if (pipe != null) { try { pipe[0].close(); } catch (Throwable ignored) {} pipe = null; }
    }

    private void finish() {
        if (done) return;
        done = true; close();
        if (t.parts() == 0 && note == null) note = "No words were heard, so this recording has no text.";
        save();
    }

    private void save() {
        if (t.parts() == 0) return;
        try (FileOutputStream o = new FileOutputStream(file)) { o.write(t.markdown().getBytes(StandardCharsets.UTF_8)); }
        catch (Exception e) { note = "The text could not be saved: " + e.getMessage(); }
    }
}
