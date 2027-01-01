package pl.dyktafon;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Answers the Garmin watch. Garmin Connect passes a request of the watch on to http://127.0.0.1 on this phone; this listens
 * there, on the loopback address only, so nothing outside the phone can reach it. Every request needs the header X-Watch with
 * the watch's key: a web page cannot send that header without being asked first (this never agrees), and what the key is worth
 * is decided by the program. Pure Java, no Android, so it is tested on a computer. The same file is in Codec2 Recorder and Prisoner 15.
 */
abstract class WatchLink {
    static final String REFUSED = "";
    private static final int MAX = 16384, TIMEOUT = 3000;
    private final ServerSocket server;

    WatchLink(int port) throws IOException {
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new java.net.InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), port), 8);
        Thread t = new Thread(this::run, "watch"); t.setDaemon(true); t.start();
    }

    /** The JSON answer, null for an unknown path, REFUSED for a key that is not welcome. Called one at a time, on the link's own thread. */
    abstract String answer(String path, Map<String, String> q, String key);

    void close() { try { server.close(); } catch (IOException ignored) {} }

    private void run() {
        while (!server.isClosed()) {
            try (Socket s = server.accept()) {
                s.setSoTimeout(TIMEOUT); serve(s);
            } catch (Exception e) { /* a broken request never stops the link */ if (server.isClosed()) return; }
        }
    }

    private void serve(Socket s) throws IOException {
        String head = head(s.getInputStream()); if (head == null) { reply(s, 400, "{}"); return; }
        String[] lines = head.split("\r?\n"), first = lines[0].split(" ");
        if (first.length < 3) { reply(s, 400, "{}"); return; }
        if (!first[0].equals("GET")) { reply(s, 405, "{}"); return; }
        String key = null;
        for (int i = 1; i < lines.length; i++) { int c = lines[i].indexOf(':'); if (c > 0 && lines[i].substring(0, c).trim().equalsIgnoreCase("X-Watch")) key = lines[i].substring(c + 1).trim(); }
        if (key == null || key.isEmpty() || key.length() > 64) { reply(s, 403, "{}"); return; }
        int m = first[1].indexOf('?'); Map<String, String> q = new HashMap<>();
        if (m >= 0) for (String p : first[1].substring(m + 1).split("&")) { int e = p.indexOf('='); if (e > 0) q.put(decode(p.substring(0, e)), decode(p.substring(e + 1))); }
        String a;
        try { a = answer(m < 0 ? first[1] : first[1].substring(0, m), q, key); } catch (RuntimeException e) { reply(s, 500, "{}"); return; }
        if (a == null) reply(s, 404, "{}"); else if (a.equals(REFUSED)) reply(s, 403, "{}"); else reply(s, 200, a);
    }

    private static String decode(String t) { try { return URLDecoder.decode(t, "UTF-8"); } catch (Exception e) { return ""; } }

    /** Everything up to the empty line, or null when it is too long or never comes. */
    private static String head(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); int c, ends = 0;
        long until = System.nanoTime() + TIMEOUT * 1000000L;
        while ((c = in.read()) >= 0) {
            if (b.size() > MAX || System.nanoTime() > until) return null;
            b.write(c); if (c == '\n') { if (++ends == 2) return new String(b.toByteArray(), StandardCharsets.UTF_8); } else if (c != '\r') ends = 0;
        }
        return null;
    }

    private static void reply(Socket s, int code, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String word = code == 200 ? "OK" : "No";
        s.getOutputStream().write(("HTTP/1.1 " + code + " " + word + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        s.getOutputStream().write(body); s.getOutputStream().flush();
    }
}
