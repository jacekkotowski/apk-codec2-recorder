package pl.dyktafon;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Playback levelling, tried and not kept (PLAN.md "Levelling at playback": it failed on real meetings); kept here for the tests. A quiet turn, such as a question from the back of the room, is raised
 * towards the main speaker's level. The player hands it each decoded block and gets blocks back AHEAD blocks later, so each turn is seen
 * before it is played. Turns are the sound ABOVE_DB above the quietest tenth of the last HISTORY frames and the frames ahead, gaps under
 * JOIN frames joined, pieces under SHORTEST frames dropped; the main level is the median of the louder half of the turns' levels (each the
 * 90th percentile of its 20 ms levels), remembered with a fall of TOP_FALL_DB a second; a turn is raised by at most MOST_DB, the change
 * smoothed over about 100 ms. A turn more than NOT_VOICE_DB below the main level is noise or echo (the start and end of a recording, a hall's
 * echo fading out), not a quieter person, and is left as it is, like loud turns and pauses; the recording itself is never changed.
 */
final class Leveller {
    static final int FRAME = 320, AHEAD = 3, HISTORY = 500, JOIN = 15, SHORTEST = 10;
    static final double ABOVE_DB = 6, MOST_DB = 15, NOT_VOICE_DB = 25, TOP_FALL_DB = 1, FS = 16000;
    /** Recordings keep headroom for the decoder's peaks, so playback raises them with a look-ahead limiter that cannot clip. */
    static final double PLAY_GAIN = 2;

    private final ArrayDeque<double[]> queue = new ArrayDeque<>();
    private double[] e = new double[1024];   // 20 ms levels in dB, frame base + i
    private int base, ne, outFrame;          // ne: frames known (absolute), outFrame: first frame not yet played
    private double top = -999, lastG;

    void reset() { queue.clear(); base = 0; ne = 0; outFrame = 0; top = -999; lastG = 0; }

    /** Takes a decoded block; returns the block to play now, levelled, or null while the look-ahead fills. */
    double[] push(short[] pcm, int n) {
        double[] x = new double[n]; for (int i = 0; i < n; i++) x[i] = pcm[i];
        for (int s = 0; s < n; s += FRAME) {
            int m = Math.min(FRAME, n - s); double q = 0; for (int i = s; i < s + m; i++) q += x[i] * x[i];
            if (ne - base == e.length) e = Arrays.copyOf(e, e.length * 2);
            e[ne++ - base] = 10 * Math.log10(q / m + 1);
        }
        queue.add(x);
        return queue.size() > AHEAD ? level(queue.poll()) : null;
    }

    /** At the end: the next block still waiting, levelled, or null when all are played. */
    double[] flush() { return queue.isEmpty() ? null : level(queue.poll()); }

    /** x times PLAY_GAIN through the limiter, into out. */
    static void play(double[] x, int n, Limiter l, short[] out) { for (int i = 0; i < n; i++) out[i] = (short) Math.round(l.process(x[i] * PLAY_GAIN)); }

    private double[] level(double[] x) {
        int nf = (x.length + FRAME - 1) / FRAME, o = outFrame, lo = Math.max(base, o - HISTORY), hi = ne, w = hi - lo;
        double[] v = Arrays.copyOfRange(e, lo - base, hi - base), sorted = v.clone(); Arrays.sort(sorted);
        double floor = sorted[Math.min(w - 1, w / 10)];
        boolean[] sp = new boolean[w]; for (int i = 0; i < w; i++) sp[i] = v[i] > floor + ABOVE_DB;
        int[] next = new int[w + 1]; next[w] = Integer.MAX_VALUE / 2; for (int i = w - 1; i >= 0; i--) next[i] = sp[i] ? i : next[i + 1];
        double[] target = new double[w], lv = new double[w]; int[] segA = new int[w], segB = new int[w]; int ns = 0;
        for (int i = 0; i < w; ) {
            if (!sp[i]) { i++; continue; }
            int j = i; while (j < w && (sp[j] || next[j] < Math.min(w, j + JOIN))) j++;
            if (j - i >= SHORTEST) {
                int c = 0; double[] t = new double[j - i]; for (int k = i; k < j; k++) if (sp[k]) t[c++] = v[k];
                t = Arrays.copyOf(t, c); Arrays.sort(t); lv[ns] = t[Math.min(c - 1, (int) (0.9 * c))]; segA[ns] = i; segB[ns] = j; ns++;
            }
            i = j;
        }
        top -= TOP_FALL_DB * x.length / FS;
        if (ns > 0) { double[] l = Arrays.copyOf(lv, ns); Arrays.sort(l); top = Math.max(top, l[ns / 2 + (ns - ns / 2) / 2]); }
        for (int s = 0; s < ns; s++) { double g = top - lv[s] > NOT_VOICE_DB ? 0 : Math.max(0, Math.min(MOST_DB, top - lv[s])); for (int k = segA[s]; k < segB[s]; k++) target[k] = g; }
        double[] g = box(box(target));
        double[] y = new double[x.length], gf = new double[nf + 1]; gf[0] = lastG;
        for (int f = 0; f < nf; f++) gf[f + 1] = g[o + f - lo];
        for (int i = 0; i < x.length; i++) {
            double p = (i + 0.5) / FRAME + 0.5; int f = Math.min(nf - 1, (int) p); double a = Math.min(1, p - f);   // centre of frame f is at gf[f + 1]
            y[i] = x[i] * Math.pow(10, (gf[f] + a * (gf[f + 1] - gf[f])) / 20);
        }
        lastG = gf[nf]; outFrame += nf;
        int keep = outFrame - HISTORY - base;                     // drop levels no longer needed
        if (keep > 4 * HISTORY) { System.arraycopy(e, keep, e, 0, ne - base - keep); base += keep; }
        return y;
    }

    private static double[] box(double[] a) {
        double[] b = new double[a.length];
        for (int i = 0; i < a.length; i++) { double s = 0; int c = 0; for (int k = Math.max(0, i - 2); k <= Math.min(a.length - 1, i + 2); k++) { s += a[k]; c++; } b[i] = s / c; }
        return b;
    }
}
