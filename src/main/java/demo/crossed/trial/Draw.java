package demo.crossed.trial;

import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/**
 * The time of one patient, from the seed and the numbers of the trial, arm and patient alone: Philox4x32-10 of Salmon et
 * al. (2011). So any trial can be drawn again by itself, on the CPU or the GPU.
 */
final class Draw {

    /** Steps that a hazard can have. */
    static final int STEPS = 16;
    /** Numbers of each arm: see {@link Design#numbers}. */
    static final int EACH = 11 + 2 * STEPS;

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
        float event = baseline(effect(-TornadoMath.log(share(c0)), at, design), shape, scale, at, design);
        float lost = TornadoMath.min(weibull(-TornadoMath.log(share(c1)), design.get(at + 5), design.get(at + 6)), design.get(2 * EACH));
        return event <= lost ? event : -lost;
    }

    /** Between 0 and 1, never either. */
    private static float share(int bits) {
        return ((bits >>> 9) + 0.5f) * (1f / (1 << 23));
    }

    /** The cumulative hazard that the patient would reach without the treatment, whose ratio may change once. */
    private static float effect(float sum, int at, FloatArray design) {
        float change = design.get(at + 7); // cumulative hazard without the treatment at that time
        float early = design.get(at + 8);
        float e = sum / early;
        return e <= change ? e : change + (sum - change * early) / design.get(at + 9);
    }

    /** The time at which the cumulative hazard is reached: of a Weibull distribution, or of a hazard in steps. */
    private static float baseline(float sum, float shape, float scale, int at, FloatArray design) {
        int steps = (int) design.get(at + 10);
        if (steps == 0) {
            return weibull(sum, shape, scale);
        }
        int step = 0;
        float left = sum;
        float here = length(0, steps, at, design);
        while (left > here) { // the last step has no end
            left -= here;
            step++;
            here = length(step, steps, at, design);
        }
        return design.get(at + 11 + step) + left / design.get(at + 11 + STEPS + step);
    }

    /** The cumulative hazard within one step. */
    private static float length(int step, int steps, int at, FloatArray design) {
        return step == steps - 1 ? 1e30f : design.get(at + 11 + STEPS + step) * (design.get(at + 12 + step) - design.get(at + 11 + step));
    }

    private static float weibull(float sum, float shape, float scale) {
        return scale * (shape == 1f ? sum : TornadoMath.pow(sum, 1f / shape));
    }
}
