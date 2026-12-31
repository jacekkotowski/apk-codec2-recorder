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
 * Meeting summaries (2.11; actionable minutes since 2.17.1): the text of a recording (never the sound) goes to Google's Gemini with the owner's own API key, set in SETTINGS;
 * the summary comes back in the language of the text and is put at the top of the text file. Nothing is sent without a key and a press of
 * SUMMARY. Not tested with a real key (no key in the build session).
 */
final class Summary {
    static final String KEY_PAGE = "https://aistudio.google.com/apikey";
    private static final String[] MODELS = {"gemini-flash-latest", "gemini-3.5-flash-lite"}; // 2.17.1: 2.5-flash is closed to new keys
    /** Actionable minutes of the meeting (2.17.1, the owner: tasks and deadlines, definitions made precise, doubts to settle). */
    static final String ASK = "Below is the text of a recording (usually a meeting), written by automatic speech recognition, so some words may be "
            + "wrong; [m:ss] marks where each part began, and the line under the title may say when it was recorded. Write actionable minutes of "
            + "the meeting in the same language as the text (Polish or English), in Markdown, with ### headings in that language, in this order:\n"
            + "1. One to three sentences: what the meeting was for and what came out of it.\n"
            + "2. Action items: every task that someone is to do. For each: the task as a concrete action; who does it, if a name or role was said "
            + "(otherwise \"not assigned\"); the deadline exactly as said (otherwise \"no deadline given\"), and if it was relative (\"by Friday\", "
            + "\"next week\") and the recording date is given, also the date it means in brackets, with the weekday and the full year, counted "
            + "from the recording date (work out that date's weekday first); the time [m:ss]. Include tasks that were only implied (\"someone should check\").\n"
            + "3. Decisions: what was agreed, one line each, with [m:ss].\n"
            + "4. Definitions: every term, measure or number whose meaning was defined, agreed or argued about. State the definition as precisely "
            + "as the text allows: what it counts, the formula or rule, the unit, the period, what is included and left out, and its source if "
            + "said. If the meeting left part of it vague or disputed, say exactly which part is still undefined.\n"
            + "5. Open questions: every doubt, disagreement or question left to settle. For each: the question in one sentence, the options or "
            + "views that were mentioned, and what or who is needed to settle it, if said.\n"
            + "6. Key points: other facts worth keeping, briefly.\n"
            + "Write everything, these phrases too, in the language of the text. Leave out a section with nothing in it. Use only what is in the text; do not add facts, names or dates. Where a word looks misheard "
            + "and it matters (a name, a number, a date), say so in brackets.\n\nThe text:\n\n";

    /** The summary of md, from Gemini; throws with Gemini's own message if it refuses (for example a wrong key). */
    static String of(String md, String key) throws Exception {
        Exception last = null;
        for (String model : MODELS) {
            try { return ask(model, md, key); }
            catch (NotFound e) { last = e; } // that model name is gone, or busy: try the next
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
        if (code == 429 || code == 503) throw new NotFound("Gemini's " + model + " is busy, try again later");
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
