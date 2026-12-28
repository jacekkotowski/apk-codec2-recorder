package pl.dyktafon;

import java.io.File;

/**
 * The text of a recording (2.10): what the phone's speech recognizer heard, with the time in the recording where each part began.
 * Kept beside the recording as name.md, rewritten after each part, so a crash keeps what was heard. No Android imports.
 */
final class Transcript {
    private final String title, about;
    private final StringBuilder body = new StringBuilder();
    private int parts;

    Transcript(String title, String about) { this.title = title; this.about = about; }

    /** The text file beside a recording: name.md for name.dred. */
    static File of(File recording) { return new File(recording.getParentFile(), recording.getName().replaceAll("\\.dred$", "") + ".md"); }

    /** One part of what was heard, begun secs into the recording. Empty text is left out. */
    void add(double secs, String text) {
        if (text == null || text.trim().isEmpty()) return;
        body.append('[').append(time(secs)).append("] ").append(text.trim()).append("\n\n");
        parts++;
    }

    int parts() { return parts; }

    String markdown() { return "# " + title + "\n\n" + about + "\n\n" + body; }

    /** m:ss, or h:mm:ss from an hour on. */
    static String time(double secs) {
        long s = Math.max(0, (long) secs), h = s / 3600, m = s / 60 % 60;
        return h > 0 ? String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s % 60) : String.format(java.util.Locale.US, "%d:%02d", m, s % 60);
    }
}
