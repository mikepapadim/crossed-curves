package demo.crossed.trial;

import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/**
 * The time of one patient, from the seed and the numbers of the trial, arm and patient alone: Philox4x32-10 of Salmon et
 * al. (2011). So any trial can be drawn again by itself, on the CPU or the GPU.
 */
final class Draw {

    static final int EACH = 7;

    private Draw() {
    }

    /** The time when the patient was last seen; negative if the event had not happened by then. */
    static float time(int seed, int trial, int arm, int patient, FloatArray design) {
        int c0 = patient;
        int c1 = trial;
        int c2 = arm;
        int c3 = 0;
        int k0 = seed;
        int k1 = 0x43C2;
        for (int round = 0; round < 10; round++) {
            long p0 = (c0 & 0xFFFFFFFFL) * 0xD2511F53L;
            long p1 = (c2 & 0xFFFFFFFFL) * 0xCD9E8D57L;
            int n0 = (int) (p1 >>> 32) ^ c1 ^ k0;
            int n2 = (int) (p0 >>> 32) ^ c3 ^ k1;
            c1 = (int) p1;
            c3 = (int) p0;
            c0 = n0;
            c2 = n2;
            k0 += 0x9E3779B9;
            k1 += 0xBB67AE85;
        }
        int at = arm * EACH;
        boolean second = patient < design.get(at + 2); // so many patients exactly, as in AstraZeneca's study
        float shape = second ? design.get(at + 3) : design.get(at);
        float scale = second ? design.get(at + 4) : design.get(at + 1);
        float event = weibull(share(c0), shape, scale);
        float lost = TornadoMath.min(weibull(share(c1), design.get(at + 5), design.get(at + 6)), design.get(2 * EACH));
        return event <= lost ? event : -lost;
    }

    /** Between 0 and 1, never either. */
    private static float share(int bits) {
        return ((bits >>> 9) + 0.5f) * (1f / (1 << 23));
    }

    private static float weibull(float share, float shape, float scale) {
        float e = -TornadoMath.log(share);
        return scale * (shape == 1f ? e : TornadoMath.pow(e, 1f / shape));
    }
}
