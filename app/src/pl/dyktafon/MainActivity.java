package pl.dyktafon;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.FrameLayout;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_PERM = 1, REQ_IMPORT = 2, REQ_COMPRESS = 3, REQ_SENDFILE = 4;
    private Intent sendArgs;
    private volatile float compProgress = -1; private volatile boolean compCancel;
    private String compMode; private boolean compDn, compVa;
    private static final int BG = Color.rgb(27, 36, 48);
    private WebView web;
    private String pendingMode; private boolean pendingDn, pendingVa; private int source = android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, device = 0, treble = 1; private double floorGain = 0.18, liftDb = 6, gateDb = 12, compRatio = 3; private int rumbleHz = 180; private String lang = Words.AUTO;
    private volatile Thread player;
    private volatile boolean playStop;
    private volatile long seekTo = -1; // a block, which is a second
    private volatile double playPos, playDur;
    private volatile String playName;
    private volatile String notice;

    private static volatile boolean idleSampling;
    /** The noise sample is for 16 kHz sound. The 8 kHz one 2.6 saved in noise.bin does not fit and is deleted at start. */
    private static File noiseFile(Context c) { return new File(c.getFilesDir(), "noise16.bin"); }
    static double[] loadNoise(Context c, int fs) {
        File f = noiseFile(c); if (!f.exists() || fs != Dred.FS) return null;
        try (java.io.DataInputStream in = new java.io.DataInputStream(new FileInputStream(f))) {
            double[] p = new double[Denoiser.bins(fs)]; for (int i = 0; i < p.length; i++) p[i] = in.readDouble(); return p;
        } catch (Exception e) { return null; }
    }
    static void saveNoise(Context c, double[] p) {
        if (p == null || p.length != Denoiser.bins(Dred.FS)) return;
        try (java.io.DataOutputStream o = new java.io.DataOutputStream(new FileOutputStream(noiseFile(c)))) { for (double v : p) o.writeDouble(v); } catch (Exception ignored) {}
    }
    private void sampleIdle() {
        if (idleSampling) return;
        idleSampling = true;
        new Thread(() -> {
            android.media.AudioRecord rec = null; android.media.AudioDeviceInfo target = null;
            try {
                target = device != 0 ? RecService.route(this, device) : null;
                final int fs = Dred.FS, n = Recorder.CHUNK;
                int min = android.media.AudioRecord.getMinBufferSize(fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                rec = new android.media.AudioRecord(target != null && RecService.isBluetooth(target) && RecService.callRouted ? android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION : source, fs, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 2 * fs));
                if (rec.getState() != android.media.AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("the microphone did not start");
                if (target != null) rec.setPreferredDevice(target);
                rec.startRecording();
                Denoiser d = new Denoiser(fs, n, null); d.reduce = false;
                short[] pcm = new short[n]; double[] x = new double[n]; double hx = 0, hy = 0, hp = Math.pow(0.92, 8000.0 / fs);
                for (int skip = 0; skip < 8; skip++) rec.read(pcm, 0, n); // let the microphone settle
                d.startSample(2);
                while (d.sampling()) {
                    int got = 0; while (got < n) { int r = rec.read(pcm, got, n - got); if (r < 0) throw new IllegalStateException("read error " + r); got += r; }
                    for (int i = 0; i < n; i++) { double v = pcm[i]; hy = hp * (hy + v - hx); hx = v; x[i] = hy; }
                    d.process(x, n);
                }
                saveNoise(this, d.profile());
                notice = "Noise sample saved";
            } catch (Exception e) { notice = "Noise sample failed: " + e.getMessage(); }
            finally { if (rec != null) { try { rec.stop(); } catch (Exception ignored) {} rec.release(); } try { RecService.unroute(this, target); } catch (Exception ignored) {} idleSampling = false; }
        }, "sample").start();
    }

    static String micName(android.media.AudioDeviceInfo d) {
        int t = d.getType(); String kind;
        if (t == android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC) kind = "Phone microphone";
        else if (t == android.media.AudioDeviceInfo.TYPE_USB_DEVICE || t == android.media.AudioDeviceInfo.TYPE_USB_HEADSET) kind = "USB";
        else if (t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET) kind = "Wired headset";
        else if (RecService.isBluetooth(d)) kind = "Bluetooth";
        else return null;
        String addr = d.getAddress() == null ? "" : d.getAddress();
        CharSequence pn = d.getProductName();
        String extra = RecService.isBluetooth(d) || addr.isEmpty() ? (t == android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC ? "" : String.valueOf(pn == null ? "" : pn)) : addr;
        return kind + (extra.isEmpty() ? "" : " (" + extra + ")") + " #" + d.getId();
    }

    static File dir(Context c) { File d = new File(c.getExternalFilesDir(null), "recordings"); d.mkdirs(); return d; }
    private static String jq(String s) { return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; }
    private File named(String name) { return new File(dir(this), new File(name).getName()); }

    /** The widget asked for a recording: the page starts it as soon as it is ready (2.12). */
    private volatile boolean quickRec;

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i); setIntent(i);
        if (RecWidget.REC.equals(i.getAction()) && !RecService.running && web != null) web.evaluateJavascript("quickRec()", null);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        quickRec = getIntent() != null && RecWidget.REC.equals(getIntent().getAction()) && b == null;
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        web = new WebView(this);
        web.setBackgroundColor(BG);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setBlockNetworkLoads(true);
        web.addJavascriptInterface(new Bridge(), "Android");
        // A WebView ignores its own padding, so the system-bar insets go on a parent layout.
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.addView(web, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((View v, WindowInsets i) -> {
                android.graphics.Insets p = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
                v.setPadding(p.left, p.top, p.right, p.bottom);
                return WindowInsets.CONSUMED;
            });
        } else root.setFitsSystemWindows(true);
        setContentView(root);
        SelfTestRun.restore(this);
        new File(getFilesDir(), "noise.bin").delete(); // 2.6's 8 kHz noise sample
        web.loadUrl("file:///android_asset/index.html");
        Text.spool = new File(getFilesDir(), "scribe"); // sound a closed app left behind is written now (2.11.4, 2.17)
        Asr.dropWhisper(getFilesDir()); // 2.16: TinyASR, in the APK, in place of Whisper's downloaded model
        if (!RecService.running && !Text.busy() && Asr.load()) Text.resume(asr(this));
    }

    private void startRecording(String levelName, boolean dn, boolean va) {
        int q = Dred.qOf(levelName);
        if (q < 0) { q = Dred.DEFAULT_Q; levelName = Dred.nameOf(q); }
        stopPlayback();
        Intent i = recIntent(q, dn, va).putExtra("path", newPath(this, q));
        try { startForegroundService(i); } catch (Exception e) { notice = "Can't start recording: " + e.getMessage(); }
    }

    private static String newPath(Context c, int q) { return new File(dir(c), new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(new Date()) + "_DRED-" + Dred.nameOf(q) + ".dred").getPath(); }

    private Intent recIntent(int q, boolean dn, boolean va) {
        return new Intent(this, RecService.class).putExtra("denoise", dn).putExtra("vad", va).putExtra("source", source).putExtra("device", device).putExtra("treble", treble).putExtra("floor", floorGain).putExtra("lift", liftDb).putExtra("rumble", rumbleHz).putExtra("gate", gateDb).putExtra("comp", compRatio).putExtra("q", q).putExtra("lang", lang).putExtra("words", textWords);
    }

    /** The settings as they are now, kept for a start from the watch, when this screen may not exist (2.18). */
    private void keepQuick(String levelName, boolean dn, boolean va) {
        int q = Dred.qOf(levelName); org.json.JSONObject o = new org.json.JSONObject(); Bundle b = recIntent(q < 0 ? Dred.DEFAULT_Q : q, dn, va).getExtras();
        try { for (String k : b.keySet()) { Object v = b.get(k); if (v != null) o.put(k, v instanceof Double ? "d" + v : v); } } catch (org.json.JSONException e) { return; }
        getSharedPreferences("p", 0).edit().putString("quick", o.toString()).apply();
    }

    static Intent quickIntent(Context c) {
        Intent i = new Intent(c, RecService.class);
        try {
            org.json.JSONObject o = new org.json.JSONObject(c.getSharedPreferences("p", 0).getString("quick", "{}"));
            for (java.util.Iterator<String> k = o.keys(); k.hasNext(); ) {
                String n = k.next(); Object v = o.get(n);
                if (v instanceof Boolean) i.putExtra(n, (boolean) (Boolean) v); else if (v instanceof Integer) i.putExtra(n, (int) (Integer) v);
                else if ((n.equals("floor") || n.equals("lift") || n.equals("gate") || n.equals("comp")) && v.toString().startsWith("d")) i.putExtra(n, Double.parseDouble(v.toString().substring(1)));
                else i.putExtra(n, v.toString());
            }
        } catch (Exception ignored) {} // the service has its own defaults
        return i.putExtra("path", newPath(c, i.getIntExtra("q", Dred.DEFAULT_Q)));
    }

    /** With Watch on, the recorder gets ready whenever the app is opened: Android allows it only then. */
    private void armWatch() {
        if (!getSharedPreferences("p", 0).getBoolean("watch", false) || RecService.armed) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
        Intent i = new Intent(this, RecService.class).setAction("arm");
        try { if (RecService.running) startService(i); else startForegroundService(i); } catch (Exception e) { notice = "The watch can't be used: " + e.getMessage(); }
    }
    @Override protected void onResume() { super.onResume(); armWatch(); }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code != REQ_PERM) return;
        for (int k = 0; k < perms.length; k++) {
            if (Manifest.permission.RECORD_AUDIO.equals(perms[k]) && res[k] != PackageManager.PERMISSION_GRANTED) {
                notice = "Recording needs the microphone. Allow it in Android Settings > Apps > Codec2 Recorder > Permissions.";
                pendingMode = null; return;
            }
        }
        armWatch();
        if (pendingMode != null) { startRecording(pendingMode, pendingDn, pendingVa); pendingMode = null; }
    }

    private void stopPlayback() {
        playStop = true; Thread t = player;
        if (t != null) { try { t.join(1000); } catch (InterruptedException ignored) {} }
        player = null;
    }

    private void play(String name, double fraction) {
        stopPlayback();
        File f = named(name);
        if (f.getName().endsWith(".c2")) { notice = OLD_C2; return; }
        playStop = false; playName = name; playPos = 0; playDur = 0;
        player = DredLib.thread(() -> {
            AudioTrack tr = null; DredLib.Player dec = null;
            try (RandomAccessFile in = new RandomAccessFile(f, "r")) {
                Dred.Index x = Dred.Index.of(f);
                playDur = x.seconds();
                int block = (int) Math.min(Math.max(0, x.blocks - 1), Math.floor(fraction * x.blocks));
                int min = AudioTrack.getMinBufferSize(Dred.FS, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                // Two seconds of buffer: while one block plays, the next is decoded.
                tr = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(new AudioFormat.Builder().setSampleRate(Dred.FS).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                        .setBufferSizeInBytes(Math.max(min, 4 * Dred.BLOCK_SAMPLES)).setTransferMode(AudioTrack.MODE_STREAM).build();
                byte[] bits = new byte[Dred.MAX_BLOCK]; Limiter lim = new Limiter(31000, 128, Dred.FS);
                dec = new DredLib.Player();
                long head0 = 0; int from = block; boolean started = false;
                while (!playStop) {
                    long sk = seekTo;
                    if (sk >= 0) {
                        seekTo = -1; block = (int) Math.min(x.blocks - 1, sk); from = block;
                        tr.pause(); tr.flush(); head0 = tr.getPlaybackHeadPosition(); started = false;
                        dec.close(); dec = new DredLib.Player(); // a fresh player: the sound before the seek point is not continued
                    }
                    if (block >= x.blocks) {
                        // All written: let the buffer play out, unless the user seeks back meanwhile.
                        tr.stop();
                        long end = (long) (x.blocks - from) * Dred.BLOCK_SAMPLES, deadline = System.currentTimeMillis() + 4000;
                        while (!playStop && seekTo < 0 && tr.getPlaybackHeadPosition() - head0 < end && System.currentTimeMillis() < deadline) { playPos = from + (tr.getPlaybackHeadPosition() - head0) / (double) Dred.FS; Thread.sleep(50); }
                        if (seekTo >= 0 && !playStop) continue; // the seek above flushes and starts again
                        break;
                    }
                    int m = dec.block(bits, x.read(in, block, bits));
                    boost(dec.pcm, m, lim);
                    for (int off = 0; off < m && !playStop && seekTo < 0; ) {
                        int w = tr.write(dec.pcm, off, m - off);
                        if (w < 0) throw new IllegalStateException("audio output error " + w);
                        off += w;
                        if (!started) { tr.play(); started = true; }
                        playPos = from + (tr.getPlaybackHeadPosition() - head0) / (double) Dred.FS;
                    }
                    block++;
                }
            } catch (Exception e) {
                notice = "Can't play: " + e.getMessage();
            } finally {
                if (tr != null) { try { tr.pause(); tr.flush(); } catch (Exception ignored) {} tr.release(); }
                if (dec != null) dec.close();
                if (Thread.currentThread() == player) { player = null; playName = null; }
            }
        }, "play");
        player.start();
    }

    static final String OLD_C2 = "This is a Codec 2 recording from an older version of the app. This version can't play it: open it in version 2.6 and save it as WAV.";

    /** Recordings keep headroom for the decoder's peaks, so playback raises them with a look-ahead limiter that cannot clip. */
    private static final double PLAY_GAIN = 2;
    private static void boost(short[] pcm, int n, Limiter l) { for (int i = 0; i < n; i++) pcm[i] = (short) Math.round(l.process(pcm[i] * PLAY_GAIN)); }

    static byte[] wavHeader(int dataBytes, int fs) {
        byte[] h = new byte[44]; java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()); b.putInt(36 + dataBytes); b.put("WAVEfmt ".getBytes()); b.putInt(16); b.putShort((short) 1); b.putShort((short) 1);
        b.putInt(fs); b.putInt(2 * fs); b.putShort((short) 2); b.putShort((short) 16); b.put("data".getBytes()); b.putInt(dataBytes);
        return h;
    }

    interface Body { void write(OutputStream o) throws Exception; }
    private void toDownloads(String display, String mime, byte[] head, InputStream body) throws Exception { toDownloads(this, display, mime, head, body); }
    static void toDownloads(Context ctx, String display, String mime, byte[] head, InputStream body) throws Exception {
        toDownloads(ctx, display, mime, o -> { if (head != null) o.write(head); byte[] buf = new byte[8192]; int k; while ((k = body.read(buf)) > 0) o.write(buf, 0, k); });
    }
    static void toDownloads(Context ctx, String display, String mime, Body body) throws Exception {
        ContentValues v = new ContentValues();
        v.put(MediaStore.Downloads.DISPLAY_NAME, display);
        v.put(MediaStore.Downloads.MIME_TYPE, mime);
        v.put(MediaStore.Downloads.RELATIVE_PATH, "Download/Codec2Recorder");
        ContentResolver r = ctx.getContentResolver();
        Uri u = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (u == null) throw new IllegalStateException("Android refused to create the file");
        boolean ok = false;
        try (OutputStream o = new java.io.BufferedOutputStream(r.openOutputStream(u), 65536)) { body.write(o); ok = true; }
        finally { if (!ok) try { r.delete(u, null, null); } catch (Exception ignored) {} }
    }

    private String displayName(Uri u) {
        try (android.database.Cursor c = getContentResolver().query(u, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) {}
        return "audio";
    }

    /** Codes an existing sound or video file through the voice chain into a new .dred recording. */
    private void compress(Uri u, String levelName, boolean dn, boolean va) {
        compCancel = false; compProgress = 0;
        final int sens = RecService.sensitivity; final double hold = RecService.holdSeconds; final int manual = RecService.gainDbLive;
        DredLib.thread(() -> {
            android.media.MediaExtractor ex = new android.media.MediaExtractor();
            android.media.MediaCodec dec = null; File out = null; boolean ok = false;
            try {
                ex.setDataSource(this, u, null);
                int track = -1; android.media.MediaFormat fmt = null;
                for (int i = 0; i < ex.getTrackCount(); i++) { android.media.MediaFormat f = ex.getTrackFormat(i); String m = f.getString(android.media.MediaFormat.KEY_MIME); if (m != null && m.startsWith("audio/")) { track = i; fmt = f; break; } }
                if (track < 0) throw new IllegalStateException("no audio found in this file");
                ex.selectTrack(track);
                final long durUs = fmt.containsKey(android.media.MediaFormat.KEY_DURATION) ? fmt.getLong(android.media.MediaFormat.KEY_DURATION) : 0;
                dec = android.media.MediaCodec.createDecoderByType(fmt.getString(android.media.MediaFormat.KEY_MIME));
                dec.configure(fmt, null, null, 0); dec.start();
                int q = Dred.qOf(levelName); if (q < 0) { q = Dred.DEFAULT_Q; }
                String tag = "_DRED-" + Dred.nameOf(q);
                String base = displayName(u).replaceAll("\\.[^.]*$", "").replaceAll("[^\\p{L}\\p{N} _.-]", "_");
                out = new File(dir(this), base + tag + ".dred");
                for (int k = 2; out.exists(); k++) out = new File(dir(this), base + tag + "_" + k + ".dred");
                final int n = Recorder.CHUNK;
                try (java.io.BufferedOutputStream os = new java.io.BufferedOutputStream(new FileOutputStream(out));
                     Recorder rec = new Recorder(os, q, va, new VoiceChain(Dred.FS, VoiceChain.CEILING_DRED, n, dn, floorGain, treble, loadNoise(this, Dred.FS), rumbleHz, liftDb, gateDb, compRatio))) {
                    final short[] pcm = new short[n]; final int[] fill = {0};
                    Resampler rs = null; int channels = 1; boolean isFloat = false;
                    android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();
                    boolean inEnd = false, outEnd = false;
                    while (!outEnd && !compCancel) {
                        if (!inEnd) {
                            int ii = dec.dequeueInputBuffer(5000);
                            if (ii >= 0) {
                                int sz = ex.readSampleData(dec.getInputBuffer(ii), 0);
                                if (sz < 0) { dec.queueInputBuffer(ii, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEnd = true; }
                                else { dec.queueInputBuffer(ii, 0, sz, ex.getSampleTime(), 0); if (durUs > 0) compProgress = Math.min(0.99f, ex.getSampleTime() / (float) durUs); ex.advance(); }
                            }
                        }
                        int oi = dec.dequeueOutputBuffer(info, 5000);
                        if (oi == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { rs = null; }
                        if (oi >= 0) {
                            if (rs == null) {
                                android.media.MediaFormat of = dec.getOutputFormat();
                                channels = of.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT);
                                isFloat = of.containsKey(android.media.MediaFormat.KEY_PCM_ENCODING) && of.getInteger(android.media.MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT;
                                rs = new Resampler(of.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE), Dred.FS, v -> {
                                    pcm[fill[0]++] = (short) Math.max(-32767, Math.min(32767, Math.round(v)));
                                    if (fill[0] == n) { fill[0] = 0; rec.chunk(pcm, manual, sens, hold); }
                                });
                            }
                            java.nio.ByteBuffer ob = dec.getOutputBuffer(oi).order(java.nio.ByteOrder.nativeOrder());
                            ob.position(info.offset); ob.limit(info.offset + info.size);
                            while (ob.remaining() >= channels * (isFloat ? 4 : 2)) {
                                double m = 0;
                                for (int c = 0; c < channels; c++) m += isFloat ? ob.getFloat() * 32767.0 : ob.getShort();
                                rs.put(m / channels);
                            }
                            dec.releaseOutputBuffer(oi, false);
                            if ((info.flags & android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEnd = true;
                        }
                    }
                    ok = !compCancel;
                    if (ok) rec.finish();
                }
                if (ok) notice = "Compressed to " + out.getName() + " (" + (out.length() / 1024) + " kB)"; else notice = "Compression cancelled";
            } catch (Exception e) {
                ok = false;
                notice = "Can't compress this file: " + e.getMessage();
            } finally {
                if (!ok && out != null) out.delete();
                try { if (dec != null) { dec.stop(); dec.release(); } } catch (Exception ignored) {}
                ex.release();
                compProgress = -1;
            }
        }, "compress").start();
    }

    /** Largest file the radio link takes. At the fast speed this is already about 20 minutes on air. */
    static final int MAX_SEND = 100 * 1024;
    /** Copies the chosen file into the app's cache under a short safe name, then starts sending it. */
    private void sendPicked(Uri u, Intent args) {
        new Thread(() -> {
            try (InputStream in = new BufferedInputStream(getContentResolver().openInputStream(u))) {
                String nm = displayName(u).replaceAll("[^\\p{L}\\p{N} _.-]", "_");
                int dot = nm.lastIndexOf('.'); String ext = dot > 0 && nm.length() - dot <= 10 ? nm.substring(dot) : "", base = ext.isEmpty() ? nm : nm.substring(0, dot);
                while ((base + ext).getBytes(java.nio.charset.StandardCharsets.UTF_8).length > Fountain.MAX_NAME && base.length() > 1) base = base.substring(0, base.length() - 1);
                File d = new File(getCacheDir(), "send"); d.mkdirs();
                File[] old = d.listFiles(); if (old != null) for (File o : old) o.delete();
                File f = new File(d, base + ext); long n = 0; int k; byte[] buf = new byte[8192];
                try (FileOutputStream o = new FileOutputStream(f)) { while ((k = in.read(buf)) > 0) { n += k; if (n > MAX_SEND) break; o.write(buf, 0, k); } }
                if (n > MAX_SEND) { f.delete(); notice = "This file is larger than 100 kB. That is too long for a radio link: shrink it first."; return; }
                if (n == 0) { f.delete(); notice = "This file is empty."; return; }
                runOnUiThread(() -> startRadio(args.putExtra("path", f.getPath())));
            } catch (Exception e) { notice = "Can't read this file: " + e.getMessage(); }
        }, "pick").start();
    }
    /** Starts one radio job. Recording and the radio link both need the microphone, so only one runs at a time. Returns false if it could not start. */
    private boolean radioReady() {
        if (RecService.running) { notice = "Stop the recording first."; return false; }
        if (RadioService.running) return false;
        if (SelfTestRun.running()) { notice = "The self-test is running."; return false; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { notice = "Allow the microphone, then press again."; requestPermissions(Build.VERSION.SDK_INT >= 33 ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS} : new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM); return false; }
        return true;
    }
    private void startRadio(Intent i) {
        if (!radioReady()) return;
        stopPlayback();
        try { startForegroundService(i.setClass(this, RadioService.class)); } catch (Exception e) { notice = "Can't start the radio link: " + e.getMessage(); }
    }

    /** Starts the self-test or the 30 s test clip. They use the microphone, so they run only when nothing else does; the screen stays on meanwhile. */
    private void startTest(boolean clip) {
        if (SelfTestRun.running()) return;
        if (!radioReady()) return;
        stopPlayback();
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Runnable off = () -> runOnUiThread(() -> getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
        if (clip) SelfTestRun.clip(this, source, off); else SelfTestRun.runAll(this, off);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_SENDFILE) { if (res == RESULT_OK && data != null && data.getData() != null && sendArgs != null) sendPicked(data.getData(), sendArgs); return; }
        if (req == REQ_COMPRESS) { if (res == RESULT_OK && data != null && data.getData() != null) compress(data.getData(), compMode, compDn, compVa); return; }
        if (req != REQ_IMPORT || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        new Thread(() -> {
            try (InputStream in = new BufferedInputStream(getContentResolver().openInputStream(u))) {
                byte[] h = new byte[Dred.HEADER]; int got = 0, k;
                while (got < h.length && (k = in.read(h, got, h.length - got)) > 0) got += k;
                int q;
                try { q = Dred.readHeader(java.util.Arrays.copyOf(h, got)); }
                catch (Dred.BadFile e) { // not a .dred file: compress it as sound (2.10.1, one ADD FILE button)
                    if (got >= 4 && h[0] == 'D' && h[1] == 'R' && h[2] == 'E' && h[3] == 'D') { notice = e.getMessage(); return; }
                    runOnUiThread(() -> compress(u, compMode, compDn, compVa)); return;
                }
                String nm = "import_" + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(new Date()) + "_DRED-" + Dred.nameOf(q) + ".dred";
                try (FileOutputStream o = new FileOutputStream(new File(dir(this), nm))) {
                    o.write(h); byte[] buf = new byte[8192];
                    while ((k = in.read(buf)) > 0) o.write(buf, 0, k);
                }
                notice = "Imported " + nm;
            } catch (Exception e) { notice = "Import failed: " + e.getMessage(); }
        }).start();
    }

    private volatile boolean making, summing;

    /** TinyASR's models (2.16): in the APK, unpacked into files/asr/ when first needed. */
    static Asr.Model asr(android.content.Context c) { android.content.Context a = c.getApplicationContext(); return Asr.shared(new File(a.getFilesDir(), "asr"), n -> a.getAssets().open(n)); }

    /** Text for a recording already made (2.11; one full TinyASR pass with paragraphs and word times since 2.17): decoded block by block. */
    private void makeText(String name) {
        File f = named(name);
        if (making) { notice = "Text is being made for another recording."; return; }
        if (name.endsWith(".c2")) { notice = OLD_C2; return; }
        if (!Asr.load()) { notice = "TinyASR did not load on this phone: " + Asr.why(); return; }
        making = true;
        String l = Words.OFF.equals(lang) ? Words.AUTO : lang;
        DredLib.thread(() -> {
            try (RandomAccessFile in = new RandomAccessFile(f, "r"); DredLib.Player p = new DredLib.Player()) {
                Dred.Index x = Dred.Index.of(f);
                Text.Pass pass = new Text.Pass(asr(MainActivity.this), Asr.lang(l), Text.hint(name), textWords);
                byte[] bits = new byte[Dred.MAX_BLOCK]; Limiter lim = new Limiter(31000, 128, Dred.FS); short[] fr = new short[Text.FRAME];
                for (int i = 0; i < x.blocks; i++) {
                    int n = p.block(bits, x.read(in, i, bits)); boost(p.pcm, n, lim);
                    for (int k = 0; k + Text.FRAME <= n; k += Text.FRAME) { System.arraycopy(p.pcm, k, fr, 0, Text.FRAME); pass.push(fr, i * (double) Dred.BLOCK_SAMPLES / Dred.FS + k / (double) Dred.FS); }
                    makeProgress = (i + 1) / (double) x.blocks;
                }
                String about = "Text by TinyASR, offline on the phone (" + (pass.lang() == Asr.EN ? "English" : "Polish") + "), made " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date()) + " from the recording; times are where each part began.";
                notice = Text.save(f, about, pass.finish()) ? "Text made for " + name.replaceAll("\\.dred$", "") : "No words were heard in " + name.replaceAll("\\.dred$", "") + ".";
            } catch (Exception e) { notice = "Making the text failed: " + e.getMessage(); }
            finally { making = false; makeProgress = -1; }
        }, "maketext").start();
    }
    private volatile double makeProgress = -1;
    /** Names and words TinyASR should expect (2.17, MORE SETTINGS), and the recording's own name when it was given one: word hints. */
    private volatile String textWords = "";

    /** A summary of a recording's text by Gemini (2.11), with the owner's key; put at the top of the text file. */
    private void summarise(String name) {
        String key = getSharedPreferences("p", 0).getString("gemini", "");
        if (key.isEmpty()) { notice = "Put your Gemini API key in SETTINGS first (GET A KEY shows where)."; return; }
        if (summing) return;
        File md = Transcript.of(named(name));
        if (!md.exists()) { notice = "This recording has no text yet."; return; }
        summing = true; notice = "Writing the summary… (the text goes to Google)";
        new Thread(() -> {
            try {
                String t = new String(java.nio.file.Files.readAllBytes(md.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                String sum = Summary.of(t, key);
                String now = new String(java.nio.file.Files.readAllBytes(md.toPath()), java.nio.charset.StandardCharsets.UTF_8); // the text may have grown meanwhile
                try (FileOutputStream o = new FileOutputStream(md)) { o.write(Transcript.withSummary(now, sum).getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
                notice = "Summary added at the top of the text.";
            } catch (Exception e) { notice = "No summary: " + e.getMessage(); }
            finally { summing = false; }
        }).start();
    }

    private String version() { try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return "?"; } }

    private void browse(String url) { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception e) { notice = "No browser to open " + url; } }

    /** Level and length of a recording, kept while the file is unchanged, because reading the length means walking every block. */
    private static final class Info { int q; double secs; long size, time; }
    private final java.util.HashMap<String, Info> infos = new java.util.HashMap<>();
    private synchronized Info info(File f) throws java.io.IOException {
        Info i = infos.get(f.getName());
        if (i != null && i.size == f.length() && i.time == f.lastModified()) return i;
        Dred.Index x = Dred.Index.of(f);
        i = new Info(); i.q = x.q; i.secs = x.seconds(); i.size = f.length(); i.time = f.lastModified();
        infos.put(f.getName(), i); return i;
    }

    class Bridge {
        @JavascriptInterface public void quick(String mode, boolean dn, boolean va) { keepQuick(mode, dn, va); }
        @JavascriptInterface public boolean watchOn() { return getSharedPreferences("p", 0).getBoolean("watch", false); }
        @JavascriptInterface public void watch(boolean on) {
            getSharedPreferences("p", 0).edit().putBoolean("watch", on).remove("watchKey").apply(); // switched on again: the next watch that asks is the one
            runOnUiThread(() -> {
                if (!on) { if (RecService.armed) startService(new Intent(MainActivity.this, RecService.class).setAction("disarm")); return; }
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) armWatch();
                else requestPermissions(Build.VERSION.SDK_INT >= 33 ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS} : new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM);
            });
        }
        @JavascriptInterface public boolean quickRec() { boolean q = quickRec && !RecService.running; quickRec = false; return q; }
        @JavascriptInterface public String status() {
            String n = notice; notice = null;
            String err = RecService.error; RecService.error = null;
            StringBuilder s = new StringBuilder("{\"rec\":").append(RecService.running).append(",\"paused\":").append(RecService.paused).append(",\"waiting\":").append(RecService.waiting).append(",\"vad\":").append(RecService.vadMeter).append(",\"clip\":").append(System.currentTimeMillis() < RecService.clipUntil).append(",\"comp\":").append(compProgress).append(",\"gain\":").append(RecService.gainNow).append(",\"routed\":").append(jq(RecService.routed == null ? "" : RecService.routed))
                    .append(",\"level\":").append(RecService.level).append(",\"secs\":").append(RecService.secs)
                    .append(",\"bytes\":").append(RecService.bytesWritten)
                    .append(",\"play\":").append(playName == null ? "null" : jq(playName))
                    .append(",\"pos\":").append(playPos).append(",\"dur\":").append(playDur);
            String rn = RecService.notice; RecService.notice = null;
            String msg = err != null ? err : (rn != null ? rn : n);
            if (msg == null) { msg = Words.note; Words.note = null; }
            if (msg == null) { msg = Text.note; Text.note = null; }
            String wl = Text.last != null ? Text.last : Words.last, ws = Text.state != null ? Text.state : Words.state;
            s.append(",\"words\":").append(wl == null ? "null" : jq(wl)).append(",\"wstate\":").append(ws == null ? "null" : jq(ws));
            s.append(",\"wbusy\":").append(Text.busy() || making).append(",\"mk\":").append(makeProgress).append(",\"asr\":").append(Asr.load()).append(",\"ver\":").append(jq(version()))
             .append(",\"gkey\":").append(!getSharedPreferences("p", 0).getString("gemini", "").isEmpty()).append(",\"summing\":").append(summing);
            s.append(",\"sampling\":").append(idleSampling || RecService.sampling || RecService.sampleReq).append(",\"hasNoise\":").append(noiseFile(MainActivity.this).exists());
            String re = RadioService.error; RadioService.error = null; String rnote = RadioService.notice; RadioService.notice = null;
            if (msg == null) msg = re != null ? re : rnote;
            double left = RadioService.totalSecs > 0 ? Math.max(0, RadioService.totalSecs - (System.currentTimeMillis() - RadioService.startedMs) / 1000.0) : 0;
            s.append(",\"radio\":{\"on\":").append(RadioService.running).append(",\"op\":").append(jq(RadioService.op)).append(",\"talk\":").append(RadioService.talk)
                    .append(",\"sent\":").append(RadioService.sent).append(",\"frames\":").append(RadioService.frames).append(",\"got\":").append(RadioService.got).append(",\"needed\":").append(RadioService.needed)
                    .append(",\"sync\":").append(RadioService.sync != 0).append(",\"snr\":").append(Float.isFinite(RadioService.snr) ? RadioService.snr : 0).append(",\"level\":").append(RadioService.level).append(",\"left\":").append(left)
                    .append(",\"secs\":").append(RadioService.secs).append(",\"total\":").append(RadioService.totalSecs).append(",\"message\":").append(RadioService.messageSecs(MainActivity.this)).append("}");
            s.append(",\"msg\":").append(msg == null ? "null" : jq(msg)).append("}");
            return s.toString();
        }
        private void radio(Intent i) { runOnUiThread(() -> startRadio(i)); }
        /** Lets the user pick any file, then sends it. */
        @JavascriptInterface public void radioSendFile(int mode, int extra, boolean repeat) {
            runOnUiThread(() -> {
                if (!radioReady()) return;
                sendArgs = new Intent().putExtra("op", "send").putExtra("mode", mode).putExtra("extra", extra).putExtra("repeat", repeat);
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_SENDFILE);
            });
        }
        @JavascriptInterface public void radioSend(String name, int mode, int extra, boolean repeat) { radio(new Intent().putExtra("op", "send").putExtra("path", named(name).getPath()).putExtra("mode", mode).putExtra("extra", extra).putExtra("repeat", repeat)); }
        @JavascriptInterface public void radioReceive(int mode) { radio(new Intent().putExtra("op", "receive").putExtra("mode", mode)); }
        @JavascriptInterface public void radioTone() { radio(new Intent().putExtra("op", "tone")); }
        /** RADE voice messages: record with the recording settings, play (as recorded or as RADE), send, listen. */
        @JavascriptInterface public void radeRecord(boolean dn) { radio(new Intent().putExtra("op", "rade_rec").putExtra("denoise", dn).putExtra("source", source).putExtra("device", device).putExtra("treble", treble).putExtra("floor", floorGain).putExtra("lift", liftDb).putExtra("rumble", rumbleHz).putExtra("gate", gateDb).putExtra("comp", compRatio)); }
        @JavascriptInterface public void radePlay(boolean asRade) { if (RadioService.messageSecs(MainActivity.this) > 0) radio(new Intent().putExtra("op", "rade_play").putExtra("asRade", asRade)); else notice = "Record a message first."; }
        @JavascriptInterface public void radeSend() { if (RadioService.messageSecs(MainActivity.this) > 0) radio(new Intent().putExtra("op", "rade_send")); else notice = "Record a message first."; }
        @JavascriptInterface public void radeListen(boolean playAlong) { radio(new Intent().putExtra("op", "rade_listen").putExtra("playAlong", playAlong)); }
        @JavascriptInterface public void radioStop() { RadioService.running = false; }
        @JavascriptInterface public String list() {
            File[] fs = dir(MainActivity.this).listFiles();
            if (fs == null) return "[]";
            Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            StringBuilder s = new StringBuilder("[");
            for (File f : fs) {
                if (RecService.running && f.getPath().equals(RecService.file) || f.getName().endsWith(".md")) continue;
                String level; double secs; boolean old = false;
                if (f.getName().endsWith(".c2")) { level = "Codec 2, older version"; secs = 0; old = true; } // listed so nothing vanishes; share and delete only
                else {
                    try { Info i = info(f); level = "DRED " + Dred.nameOf(i.q); secs = i.secs; } catch (Exception e) { continue; }
                }
                if (s.length() > 1) s.append(',');
                s.append("{\"name\":").append(jq(f.getName())).append(",\"mode\":").append(jq(level)).append(",\"secs\":").append(secs)
                        .append(",\"bytes\":").append(f.length()).append(",\"time\":").append(f.lastModified()).append(",\"old\":").append(old).append(",\"text\":").append(Transcript.of(f).exists()).append('}');
            }
            return s.append(']').toString();
        }
        @JavascriptInterface public void startRec(String mode, boolean dn, boolean va) {
            runOnUiThread(() -> {
                if (RadioService.running) { notice = "Stop the radio link first."; return; }
                if (SelfTestRun.running()) { notice = "The self-test is running."; return; }
                boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
                boolean nt = (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) && (Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED);
                if (mic && (nt || getSharedPreferences("p", 0).getBoolean("asked2", false))) { startRecording(mode, dn, va); return; }
                pendingMode = mode; pendingDn = dn; pendingVa = va;
                getSharedPreferences("p", 0).edit().putBoolean("asked2", true).apply();
                requestPermissions(Build.VERSION.SDK_INT >= 33 ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.BLUETOOTH_CONNECT} : Build.VERSION.SDK_INT >= 31 ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.BLUETOOTH_CONNECT} : new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM);
            });
        }
        @JavascriptInterface public String microphones() {
            StringBuilder s = new StringBuilder("[");
            for (android.media.AudioDeviceInfo d : getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                String nm = micName(d); if (nm == null) continue;
                if (s.length() > 1) s.append(',');
                s.append("{\"id\":").append(d.getId()).append(",\"name\":").append(jq(nm)).append('}');
            }
            return s.append(']').toString();
        }
        @JavascriptInterface public void audioConfig(int src, int dev, int trb, double fl, int rum, double lift, double gt, double cr) { gateDb = gt; compRatio = cr; source = src; device = dev; treble = trb; floorGain = fl; rumbleHz = rum; liftDb = lift; }
        @JavascriptInterface public void recLevel(int db) { RecService.gainDbLive = db; }
        /** Text while recording (2.10): Words.OFF, AUTO, PL or EN. */
        @JavascriptInterface public void textLang(String l) { lang = l; }
        @JavascriptInterface public void textWords(String w) { textWords = w == null ? "" : w.trim(); }
        /** Each word's time (2.17): name.words, or "" if the recording has none. */
        @JavascriptInterface public String words(String name) {
            try { return new String(java.nio.file.Files.readAllBytes(Transcript.wordsOf(named(name)).toPath()), java.nio.charset.StandardCharsets.UTF_8); } catch (Exception e) { return ""; }
        }
        /** Plays a recording from a time in it (a tap on a word, 2.17). */
        @JavascriptInterface public void playAt(String name, double secs) {
            double d; try { d = Dred.Index.of(named(name)).seconds(); } catch (Exception e) { d = 0; }
            final double fr = d > 0 ? Math.max(0, Math.min(0.999, (secs - 0.3) / d)) : 0;
            runOnUiThread(() -> MainActivity.this.play(name, fr));
        }
        /** The text of a recording, or "" if it has none. */
        @JavascriptInterface public String text(String name) {
            try { return new String(java.nio.file.Files.readAllBytes(Transcript.of(named(name)).toPath()), java.nio.charset.StandardCharsets.UTF_8); } catch (Exception e) { return ""; }
        }
        @JavascriptInterface public void shareText(String name) {
            String t = text(name); if (t.isEmpty()) return;
            runOnUiThread(() -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, name.replaceAll("\\.dred$", "")).putExtra(Intent.EXTRA_TEXT, t), "Share text")));
        }
        @JavascriptInterface public void makeText(String name) { MainActivity.this.makeText(name); }
        /** Summaries (2.11): the owner's Gemini API key, kept on the phone only. */
        @JavascriptInterface public void geminiKey(String k) { getSharedPreferences("p", 0).edit().putString("gemini", k.trim()).apply(); notice = k.trim().isEmpty() ? "Key removed." : "Key saved. SUMMARY is under MORE on recordings with text."; }
        @JavascriptInterface public void keyPage() { runOnUiThread(() -> browse(Summary.KEY_PAGE)); }
        @JavascriptInterface public void summarise(String name) { MainActivity.this.summarise(name); }
        @JavascriptInterface public void hold(double s) { RecService.holdSeconds = s; }
        @JavascriptInterface public void sensitivity(int v) { RecService.sensitivity = v; }
        @JavascriptInterface public void compressFile(String mode, boolean dn, boolean va) {
            runOnUiThread(() -> {
                if (compProgress >= 0) return;
                compMode = mode; compDn = dn; compVa = va;
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"});
                startActivityForResult(i, REQ_COMPRESS);
            });
        }
        @JavascriptInterface public void cancelCompress() { compCancel = true; }
        @JavascriptInterface public void sampleNoise() {
            runOnUiThread(() -> {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM); return; }
                stopPlayback();
                if (RecService.running) RecService.sampleReq = true; else sampleIdle();
            });
        }
        @JavascriptInterface public void clearNoise() { noiseFile(MainActivity.this).delete(); notice = "Noise sample cleared"; }
        @JavascriptInterface public void stopRec() { RecService.running = false; }
        @JavascriptInterface public void pauseRec(boolean p) { RecService.paused = p; }
        @JavascriptInterface public void play(String name) { runOnUiThread(() -> MainActivity.this.play(name, 0)); }
        @JavascriptInterface public void stopPlay() { runOnUiThread(MainActivity.this::stopPlayback); }
        @JavascriptInterface public void seek(double fraction) { seekTo = (long) Math.max(0, Math.floor(fraction * playDur)); }
        @JavascriptInterface public void remove(String name) { if (name.equals(playName)) stopPlay(); Transcript.of(named(name)).delete(); Transcript.wordsOf(named(name)).delete(); named(name).delete(); }
        @JavascriptInterface public boolean rename(String name, String to) {
            String clean = to.trim().replaceAll("[^\\p{L}\\p{N} _.-]", "_");
            if (clean.isEmpty()) return false;
            String ext = name.endsWith(".c2") ? ".c2" : ".dred";
            if (!clean.endsWith(ext)) clean += ext;
            File dst = named(clean);
            File md = Transcript.of(named(name));
            if (dst.exists() || !named(name).renameTo(dst)) return false;
            if (md.exists()) md.renameTo(Transcript.of(dst));
            File wf = Transcript.wordsOf(named(name)); if (wf.exists()) wf.renameTo(Transcript.wordsOf(dst));
            return true;
        }
        @JavascriptInterface public void share(String name) {
            runOnUiThread(() -> {
                Uri u = new Uri.Builder().scheme("content").authority(getPackageName() + ".files").appendPath(new File(name).getName()).build();
                Intent i = new Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(i, "Share recording"));
            });
        }
        @JavascriptInterface public void saveFile(String name) {
            new Thread(() -> {
                try (FileInputStream in = new FileInputStream(named(name))) { toDownloads(name, "application/octet-stream", null, in); notice = "Saved to Download/Codec2Recorder: " + name; }
                catch (Exception e) { notice = "Save failed: " + e.getMessage(); }
            }).start();
        }
        @JavascriptInterface public void saveWav(String name) {
            if (name.endsWith(".c2")) { notice = OLD_C2; return; }
            DredLib.thread(() -> {
                File f = named(name);
                try (RandomAccessFile in = new RandomAccessFile(f, "r"); DredLib.Player p = new DredLib.Player()) {
                    Dred.Index x = Dred.Index.of(f);
                    String wav = name.replaceAll("\\.dred$", "") + ".wav";
                    toDownloads(MainActivity.this, wav, "audio/wav", o -> {
                        o.write(wavHeader(x.blocks * Dred.BLOCK_SAMPLES * 2, Dred.FS));
                        byte[] bits = new byte[Dred.MAX_BLOCK], b = new byte[Dred.BLOCK_SAMPLES * 2]; Limiter lim = new Limiter(31000, 128, Dred.FS);
                        for (int i = 0; i < x.blocks; i++) {
                            int m = p.block(bits, x.read(in, i, bits)); boost(p.pcm, m, lim);
                            for (int k = 0; k < m; k++) { b[2 * k] = (byte) p.pcm[k]; b[2 * k + 1] = (byte) (p.pcm[k] >> 8); }
                            o.write(b, 0, 2 * m);
                        }
                    });
                    notice = "Saved to Download/Codec2Recorder: " + wav;
                } catch (Exception e) { notice = "Save failed: " + e.getMessage(); }
            }, "wav").start();
        }
        // ---- self-test (stage 0 of ROADMAP.md): see SelfTestRun ----
        @JavascriptInterface public String testState() {
            try { return SelfTestRun.state().toString(); } catch (org.json.JSONException e) { return "{}"; }
        }
        @JavascriptInterface public void testRun() { runOnUiThread(() -> startTest(false)); }
        @JavascriptInterface public void testClip() { runOnUiThread(() -> startTest(true)); }
        @JavascriptInterface public void testCopy() {
            runOnUiThread(() -> {
                getSystemService(android.content.ClipboardManager.class).setPrimaryClip(android.content.ClipData.newPlainText("Self-test report", SelfTestRun.report()));
                notice = "Report copied. Paste it where you want it.";
            });
        }
        @JavascriptInterface public void testStop() { SelfTestRun.cancel(); }
        @JavascriptInterface public void testShare() {
            runOnUiThread(() -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, SelfTestRun.report())
                    .putExtra(Intent.EXTRA_SUBJECT, "Codec2 Recorder self-test"), "Share report")));
        }
        /** One button for files (2.10.1): a .dred file is imported as it is; any other sound is compressed with the recording settings. */
        @JavascriptInterface public void addFile(String mode, boolean dn, boolean va) {
            runOnUiThread(() -> {
                if (compProgress >= 0) return;
                compMode = mode; compDn = dn; compVa = va;
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_IMPORT);
            });
        }
        /** Shares several recordings at once (2.10.1); names separated by new lines. */
        @JavascriptInterface public void shareMany(String names) {
            runOnUiThread(() -> {
                ArrayList<Uri> us = new ArrayList<>();
                for (String n : names.split("\n")) if (!n.isEmpty() && named(n).exists()) us.add(new Uri.Builder().scheme("content").authority(getPackageName() + ".files").appendPath(new File(n).getName()).build());
                if (us.isEmpty()) return;
                Intent i = us.size() == 1 ? new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, us.get(0)) : new Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, us);
                startActivity(Intent.createChooser(i.setType("application/octet-stream").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share " + us.size() + (us.size() == 1 ? " recording" : " recordings")));
            });
        }
        @JavascriptInterface public void importFile() {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                startActivityForResult(i, REQ_IMPORT);
            });
        }
    }

    @Override protected void onPause() { SelfTestRun.cancel(); super.onPause(); } // the microphone is only good while this screen shows

    @Override protected void onDestroy() { stopPlayback(); web.destroy(); super.onDestroy(); }
}
