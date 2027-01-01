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
    private Text scribe; // text with TinyASR (2.17; Whisper 2.11 to 2.15), in place of words

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent in, int flags, int id) {
        if (in != null && "stop".equals(in.getAction())) { running = false; return START_NOT_STICKY; }
        if (in != null && "disarm".equals(in.getAction())) { disarm(); if (!running && !Text.busy()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); } return START_NOT_STICKY; }
        if (in != null && "arm".equals(in.getAction())) {
            if (!running) { try { startForeground(1, idle(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE); } catch (Exception e) { error = "The watch can't be used: " + e.getMessage(); stopSelf(); return START_NOT_STICKY; } }
            arm(); return START_NOT_STICKY;
        }
        if (in != null && !running) begin(in, false);
        return START_NOT_STICKY;
    }

    // ---- The watch (2.18). Android gives the microphone only to a service that was started while the app was on the screen. So with Watch on
    // this service starts when the app is opened and stays, not recording, and a request of the watch starts a recording inside it.
    static final int WATCH_PORT = 8917;
    static volatile boolean armed;
    private static volatile boolean heard; // the first sound of this recording has arrived
    private WatchLink link;

    private void arm() {
        if (link != null) return;
        try {
            link = new WatchLink(WATCH_PORT) { @Override String answer(String path, java.util.Map<String, String> q, String key) { return fromWatch(path, key); } };
            armed = true;
        } catch (java.io.IOException e) { error = "The watch can't be used: " + e.getMessage(); armed = false; if (!running) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); } }
    }
    private void disarm() { armed = false; if (link != null) link.close(); link = null; }
    @Override public void onDestroy() { disarm(); super.onDestroy(); }

    /** After a recording: stay for the watch, or go. */
    private void rest() {
        if (armed) { try { getSystemService(NotificationManager.class).notify(1, idle()); } catch (Exception ignored) {} }
        else { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); }
    }

    private String fromWatch(String path, String key) {
        android.content.SharedPreferences p = getSharedPreferences("p", 0); String known = p.getString("watchKey", null);
        if (known == null) p.edit().putString("watchKey", key).apply(); // the first watch after Watch was switched on
        else if (!java.security.MessageDigest.isEqual(known.getBytes(), key.getBytes())) return WatchLink.REFUSED;
        boolean began = false;
        if (path.equals("/record/start")) {
            if (!running && !RadioService.running && !SelfTestRun.running()) {
                Thread last = thread; for (int i = 0; i < 60 && last != null && last.isAlive(); i++) nap(); // the one before is still closing its file
                final Intent in = MainActivity.quickIntent(this);
                heard = false; began = true;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> { if (!running) begin(in, true); });
                for (int i = 0; i < 80 && !heard; i++) { nap(); if (i > 20 && !running) break; } // the watch says "recording" only when sound comes in
            }
        } else if (path.equals("/record/stop")) {
            if (running) { running = false; Thread t = thread; for (int i = 0; i < 60 && t != null && t.isAlive(); i++) nap(); }
        } else if (!path.equals("/record/status")) return null;
        boolean on = running && heard;
        return "{\"on\":" + on + ",\"secs\":" + (int) secs + ",\"began\":" + (began && on) + "}";
    }
    private static void nap() { try { Thread.sleep(50); } catch (InterruptedException ignored) {} }

    /** The quiet notification while nothing is recorded. */
    private Notification idle() {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CH, "Recording", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH).setContentTitle("Codec2 Recorder").setSmallIcon(R_ic()).setContentIntent(open).setOngoing(true).build();
    }

    /** inside: this service already is in the foreground, and Android must not be asked again from the background. */
    private void begin(Intent in, boolean inside) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "Recording", NotificationManager.IMPORTANCE_LOW));
        Intent stop = new Intent(this, RecService.class).setAction("stop");
        PendingIntent ps = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH).setContentTitle("Codec2 Recorder") // discreet (2.13): no "Recording" on the screen
                .setSmallIcon(R_ic()).setContentIntent(open).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Stop", ps).build()).build();
        try {
            if (inside) nm.notify(1, n); else startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } catch (Exception e) { error = "Can't record in the background: " + e.getMessage(); if (!armed) stopSelf(); return; }
        final int q = in.getIntExtra("q", Dred.DEFAULT_Q); final boolean dn = in.getBooleanExtra("denoise", false), va = in.getBooleanExtra("vad", false); final int source = in.getIntExtra("source", MediaRecorder.AudioSource.VOICE_RECOGNITION), device = in.getIntExtra("device", 0), treble = in.getIntExtra("treble", 1); final double strength = in.getDoubleExtra("floor", 0.18), lift = in.getDoubleExtra("lift", 6), gate = in.getDoubleExtra("gate", 12), comp = in.getDoubleExtra("comp", 3); final int rumble = in.getIntExtra("rumble", 180);
        final String path = in.getStringExtra("path");
        String lang = in.getStringExtra("lang"); words = null; scribe = null; Words.state = Words.OFF.equals(lang) ? null : "starting"; Words.last = null; Text.last = null; if (!Text.busy()) Text.state = null;
        String when = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(new java.util.Date());
        Text.spool = new File(getFilesDir(), "scribe");
        if (lang != null && !Words.OFF.equals(lang) && Asr.load()) {
            Words.state = null;
            scribe = new Text(MainActivity.asr(this), Asr.lang(lang), new File(path), "Recorded " + when + ". Text by TinyASR, offline on the phone (" + Words.name(lang) + "); times are where each part began.", in.getStringExtra("words"));
        } else if (lang != null && !Words.OFF.equals(lang)) {
            String no = Words.cannot(this);
            if (no != null) { notice = no; Words.state = no; }
            else words = new Words(this, lang, new File(path), when);
        }
        file = path; error = null; heard = false; running = true; paused = false; secs = 0; bytesWritten = 0; level = 0;
        buzz(new long[]{0, 70}); // one short buzz: recording (2.13)
        waiting = false; thread = DredLib.thread(() -> loop(q, path, dn, va, source, device, treble, strength, rumble, lift, gate, comp), "rec");
        thread.start();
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
                heard = true;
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
            if (scribe != null) { // TinyASR writes the whole text again; the notification stays until it is done, so Android keeps the app (2.11.4)
                try { getSystemService(NotificationManager.class).notify(1, new Notification.Builder(this, CH).setContentTitle("Codec2 Recorder").setSmallIcon(R_ic()).setOngoing(true).build()); } catch (Exception ignored) {}
                final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
                scribe.end(() -> h.post(() -> { if (!running) rest(); }));
            } else rest();
        }
    }
}
