package pl.dyktafon;

import java.io.*;
import java.nio.*;
import java.nio.file.*;

/** Plays a decoded recording (16 kHz 16-bit .raw) the way the player does, block by block: with the Leveller (lev=1, default) or without
 *  (lev=0), then x2 through the limiter. java pl.dyktafon.LV in.raw out.raw */
public class LV {
    public static void main(String[] a) throws IOException {
        byte[] in = Files.readAllBytes(Paths.get(a[0])); ShortBuffer sb = ByteBuffer.wrap(in).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        short[] all = new short[sb.remaining()]; sb.get(all);
        boolean on = !"0".equals(System.getProperty("lev", "1"));
        Leveller lev = new Leveller(); Limiter lim = new Limiter(31000, 128, Dred.FS); short[] out = new short[Dred.BLOCK_SAMPLES];
        try (OutputStream o = new BufferedOutputStream(new FileOutputStream(a[1]))) {
            for (int p = 0; p <= all.length; p += Dred.BLOCK_SAMPLES) {
                int m = Math.min(Dred.BLOCK_SAMPLES, all.length - p);
                double[] y;
                if (m > 0) { short[] blk = java.util.Arrays.copyOfRange(all, p, p + m); if (!on) { y = new double[m]; for (int i = 0; i < m; i++) y[i] = blk[i]; } else y = lev.push(blk, m); }
                else y = on ? lev.flush() : null;
                for (; y != null; y = (m > 0 || !on) ? null : lev.flush()) {
                    Leveller.play(y, y.length, lim, out);
                    ByteBuffer ob = ByteBuffer.allocate(y.length * 2).order(ByteOrder.LITTLE_ENDIAN); for (int i = 0; i < y.length; i++) ob.putShort(out[i]); o.write(ob.array());
                }
            }
        }
    }
}
