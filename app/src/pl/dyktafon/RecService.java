package pl.dyktafon;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.IBinder;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;

/** Records in a foreground service, so recording continues with the screen off. */
public class RecService extends Service {
    static volatile boolean running, paused, waiting, sampleReq, sampling;
    static volatile String notice;
    static volatile int sensitivity = 5;
    static volatile float vadMeter, gainNow;
    static volatile long clipUntil;
    static volatile int gainDbLive = -100; // -100 means automatic
    static volatile double holdSeconds = 1;
    static volatile String routed = "";
    static volatile float level;
    static volatile long bytesWritten;
    static volatile double secs;
    static volatile int frameMs;
    static volatile String file, error;
    private static final String CH = "rec";
    private Thread thread;
    private Words words; // text while recording (2.10), or null
    private Scribe scribe; // text with Whisper (2.11) when its model is on the phone, in place of words

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent in, int flags, int id) {
        if (in != null && "stop".equals(in.getAction())) { running = false; return START_NOT_STICKY; }
        if (in == null || running) return START_NOT_STICKY;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "Recording", NotificationManager.IMPORTANCE_LOW));
        Intent stop = new Intent(this, RecService.class).setAction("stop");
        PendingIntent ps = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH).setContentTitle("Codec2 Recorder") // discreet (2.13): no "Recording" on the screen
                .setSmallIcon(R_ic()).setContentIntent(open).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Stop", ps).build()).build();
        try {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } catch (Exception e) { error = "Can't record in the background: " + e.getMessage(); stopSelf(); return START_NOT_STICKY; }
        final int q = in.getIntExtra("q", Dred.DEFAULT_Q); final boolean dn = in.getBooleanExtra("denoise", false), va = in.getBooleanExtra("vad", false); final int source = in.getIntExtra("source", MediaRecorder.AudioSource.VOICE_RECOGNITION), device = in.getIntExtra("device", 0), treble = in.getIntExtra("treble", 1); final double strength = in.getDoubleExtra("floor", 0.18), lift = in.getDoubleExtra("lift", 6), gate = in.getDoubleExtra("gate", 12), comp = in.getDoubleExtra("comp", 3); final int rumble = in.getIntExtra("rumble", 180);
        final String path = in.getStringExtra("path");
        String lang = in.getStringExtra("lang"); words = null; scribe = null; Words.state = Words.OFF.equals(lang) ? null : "starting"; Words.last = null; Scribe.last = null; if (!Scribe.busy()) Scribe.state = null;
        String when = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(new java.util.Date());
        File model = WhisperLib.model(getFilesDir()); Scribe.spool = new File(getFilesDir(), "scribe");
        if (lang != null && !Words.OFF.equals(lang) && model.exists() && WhisperLib.load()) {
            Words.state = null;
            scribe = new Scribe(WhisperLib.shared(model.getPath()), WhisperLib.lang(lang), new File(path), "Recorded " + when + ". Text by Whisper " + WhisperLib.size(model) + ", offline on the phone (" + Words.name(lang) + "); times are where each part began.");
        } else if (lang != null && !Words.OFF.equals(lang)) {
            String no = Words.cannot(this);
            if (no != null) { notice = no; Words.state = no; }
            else words = new Words(this, lang, new File(path), when);
        }
        file = path; error = null; running = true; paused = false; secs = 0; bytesWritten = 0; level = 0;
        buzz(new long[]{0, 70}); // one short buzz: recording (2.13)
        waiting = false; thread = DredLib.thread(() -> loop(q, path, dn, va, source, device, treble, strength, rumble, lift, gate, comp), "rec");
        thread.start();
        return START_NOT_STICKY;
    }
    /** A short vibration to feel that recording started or stopped without looking (2.13). */
    private void buzz(long[] pattern) {
        try { android.os.Vibrator v = getSystemService(android.os.Vibrator.class); if (v != null && v.hasVibrator()) v.vibrate(android.os.VibrationEffect.createWaveform(pattern, -1)); }
        catch (Exception ignored) {}
    }

    private int R_ic() { return getResources().getIdentifier("ic", "drawable", getPackageName()); }

    /** Bluetooth mics use Android's call audio path. Returns the device to record from, or null to use the normal route. */
    static android.media.AudioDeviceInfo route(android.content.Context c, int deviceId) throws InterruptedException {
        android.media.AudioManager am = c.getSystemService(android.media.AudioManager.class);
        for (android.media.AudioDeviceInfo d : am.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS)) {
            if (d.getId() != deviceId) continue;
            if (!isBluetooth(d)) return d;
            am.setMode(android.media.AudioManager.MODE_IN_COMMUNICATION);
            boolean ok = false;
            try {
                if (Build.VERSION.SDK_INT >= 31) {
                    // Android routes calls by the headset's output side, not the microphone device itself.
                    for (android.media.AudioDeviceInfo out : am.getAvailableCommunicationDevices())
                        if (isBluetooth(out) && (ok = am.setCommunicationDevice(out))) break;
                    for (int w = 0; ok && w < 30; w++) {
                        android.media.AudioDeviceInfo cur = am.getCommunicationDevice();
                        if (cur != null && isBluetooth(cur)) break;
                        Thread.sleep(100);
                    }
                } else { am.startBluetoothSco(); am.setBluetoothScoOn(true); ok = true; }
            } catch (RuntimeException e) { ok = false; }
            if (!ok) am.setMode(android.media.AudioManager.MODE_NORMAL);
            callRouted = ok;
            Thread.sleep(ok ? 800 : 0); // the headset needs a moment to open its microphone link
            return d;
        }
        return null;
    }
    static volatile boolean callRouted;
    static void unroute(android.content.Context c, android.media.AudioDeviceInfo d) {
        if (d == null || !isBluetooth(d) || !callRouted) return;
        callRouted = false;
        android.media.AudioManager am = c.getSystemService(android.media.AudioManager.class);
        if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice(); else { am.setBluetoothScoOn(false); am.stopBluetoothSco(); }
        am.setMode(android.media.AudioManager.MODE_NORMAL);
    }
    static boolean isBluetooth(android.media.AudioDeviceInfo d) {
        return d.getType() == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO || (Build.VERSION.SDK_INT >= 31 && d.getType() == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET);
    }

    private void loop(int q, String path, boolean denoise, boolean voiceOnly, int source, int device, int treble, double strength, int rumble, double lift, double gate, double comp) {
        AudioRecord rec = null; android.media.AudioDeviceInfo target = null; Recorder r = null;
        try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(new File(path)))) {
            final int n = Recorder.CHUNK, fs = Dred.FS;
            frameMs = n * 1000 / fs;
            int min = AudioRecord.getMinBufferSize(fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            target = device != 0 ? route(this, device) : null;
            int src = target != null && isBluetooth(target) && callRouted ? MediaRecorder.AudioSource.VOICE_COMMUNICATION : source; // if the call route failed, use the plain route
            rec = new AudioRecord(src, fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 2 * fs));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("the microphone did not start");
            if (target != null) rec.setPreferredDevice(target);
            VoiceChain chain = new VoiceChain(fs, VoiceChain.CEILING_DRED, n, denoise, strength, treble, MainActivity.loadNoise(this, fs), rumble, lift, gate, comp);
            r = new Recorder(out, q, voiceOnly, chain); bytesWritten = r.bytes;
            rec.startRecording();
            android.media.AudioDeviceInfo rd = rec.getRoutedDevice();
            routed = rd == null ? "" : MainActivity.micName(rd);
            short[] pcm = new short[n];
            long silentFrames = 0; boolean warned = false, clipWarned = false;
            while (running) {
                int got = 0;
                while (got < n && running) { int k = rec.read(pcm, got, n - got); if (k < 0) throw new IllegalStateException("read error " + k); got += k; }
                if (got < n) break;
                if (paused) { level = 0; waiting = false; continue; } // nothing reaches the coder while paused
                boolean allZero = true; for (short v : pcm) if (Math.abs(v) > 1) { allZero = false; break; }
                if (allZero) { if (!warned && ++silentFrames * frameMs > 3000) { warned = true; notice = "No sound from this microphone. Try another one, or switch the headset off and on."; } } else silentFrames = 0;
                if (sampleReq) { sampleReq = false; sampling = true; chain.den.startSample(2); }
                if (words != null) words.offer(pcm, n, r.seconds()); // the raw sound, before the chain changes it
                if (scribe != null) scribe.offer(pcm, n, r.seconds());
                r.chunk(pcm, gainDbLive, sensitivity, holdSeconds);
                if (sampling && !chain.den.sampling()) { sampling = false; MainActivity.saveNoise(this, chain.den.profile()); notice = "Noise sample saved"; }
                if (chain.inputClipped && !clipWarned) { clipWarned = true; notice = "The microphone itself is overloading before the app receives the sound. Move it further away or try another audio source."; }
                vadMeter = (float) chain.meter; gainNow = (float) chain.currentGain; level = (float) chain.level; if (chain.frameClipped) clipUntil = System.currentTimeMillis() + 1000;
                waiting = r.waiting; secs = r.seconds(); bytesWritten = r.bytes;
            }
            r.finish(); secs = r.seconds(); bytesWritten = r.bytes;
        } catch (Exception e) {
            error = "Recording stopped: " + e.getMessage();
        } finally {
            if (rec != null) { try { rec.stop(); } catch (Exception ignored) {} rec.release(); }
            try { unroute(this, target); } catch (Exception ignored) {}
            if (r != null) r.close();
            running = false; level = 0; waiting = false; sampling = false;
            buzz(new long[]{0, 70, 120, 70}); // two: stopped
            final Words w = words; if (w != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(w::end);
            if (scribe != null) { // Whisper writes what is still waiting; the notification stays until it is done, so Android keeps the app (2.11.4)
                try { getSystemService(NotificationManager.class).notify(1, new Notification.Builder(this, CH).setContentTitle("Codec2 Recorder").setSmallIcon(R_ic()).setOngoing(true).build()); } catch (Exception ignored) {}
                final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
                scribe.end(() -> h.post(() -> { if (!running) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); } }));
            } else { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); }
        }
    }
}
