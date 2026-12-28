package pl.dyktafon;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Meeting summaries (2.11): the text of a recording (never the sound) goes to Google's Gemini with the owner's own API key, set in SETTINGS;
 * the summary comes back in the language of the text and is put at the top of the text file. Nothing is sent without a key and a press of
 * SUMMARY. Not tested with a real key (no key in the build session).
 */
final class Summary {
    static final String KEY_PAGE = "https://aistudio.google.com/apikey";
    private static final String[] MODELS = {"gemini-flash-latest", "gemini-2.5-flash"};
    static final String ASK = "Below is the text of a recording (a meeting, a conversation or a note), written by automatic speech recognition, so some "
            + "words may be wrong; [m:ss] marks where each part began. Write a summary in the same language as the text (Polish or English), in "
            + "Markdown: first two to four sentences on what it was about and who took part if that is clear; then the sections Key points, "
            + "Decisions, Action items (who does what, by when, if it was said) and Open questions, each as a short list under a ### heading in "
            + "the language of the text. Leave out a section with nothing in it. Use only what is in the text; do not add facts. Give the time "
            + "[m:ss] after a point where it helps to find it in the recording.\n\nThe text:\n\n";

    /** The summary of md, from Gemini; throws with Gemini's own message if it refuses (for example a wrong key). */
    static String of(String md, String key) throws Exception {
        Exception last = null;
        for (String model : MODELS) {
            try { return ask(model, md, key); }
            catch (NotFound e) { last = e; } // that model name is gone: try the next
        }
        throw last;
    }

    private static final class NotFound extends Exception { NotFound(String m) { super(m); } }

    private static String ask(String model, String md, String key) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent").openConnection();
        c.setRequestMethod("POST"); c.setDoOutput(true); c.setConnectTimeout(20_000); c.setReadTimeout(180_000);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8"); c.setRequestProperty("x-goog-api-key", key.trim());
        JSONObject body = new JSONObject().put("contents", new JSONArray().put(new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", ASK + md)))));
        try (OutputStream o = c.getOutputStream()) { o.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        int code = c.getResponseCode();
        String reply = read(code < 400 ? c.getInputStream() : c.getErrorStream());
        if (code == 404) throw new NotFound("Gemini has no model " + model);
        if (code >= 400) {
            String m = reply; try { m = new JSONObject(reply).getJSONObject("error").getString("message"); } catch (Exception ignored) {}
            throw new IllegalStateException("Gemini said: " + m);
        }
        JSONArray parts = new JSONObject(reply).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) s.append(parts.getJSONObject(i).optString("text"));
        if (s.toString().trim().isEmpty()) throw new IllegalStateException("Gemini gave no summary");
        return s.toString().trim();
    }

    private static String read(InputStream in) throws Exception {
        if (in == null) return "";
        try (InputStream i = in) { ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int k; while ((k = i.read(buf)) > 0) b.write(buf, 0, k); return b.toString("UTF-8"); }
    }
}
