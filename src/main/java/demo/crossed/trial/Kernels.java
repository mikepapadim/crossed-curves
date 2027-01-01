package demo.crossed.trial;

import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/**
 * The simulation on the GPU: {@link Smoother} once more, in 32 bits, for thousands of trials at a time. Arms are numbered
 * through: 2 * trial for control, and one more for treated. Each has room for {@code most} patients.
 */
final class Kernels {

    /** What is known of an arm after sorting: end, pilot bandwidth, events, events not after the end. */
    static final int FACTS = 4;
    /** Numbers at risk for which the time is kept: 1, 2, ... times {@link Simulation#riskStep}. */
    static final int MARKS = 40;
    /** Parts of the work. Each leaves the number of the run for every arm, so that Java sees whether the GPU did all of it. */
    static final int PARTS = 6;
    private static final float NEVER = 1e30f;
    private static final float NOTHING = 1e-9f;

    private Kernels() {
    }

    // tag::draw[]
    static void draw(KernelContext context, IntArray run, FloatArray design, FloatArray times, IntArray done, int most, int size) {
        int i = context.globalIdx;
        if (i < size) {
            int arm = i / most;
            int patient = i - arm * most;
            if (patient == most - 1) {
                done.set(arm * PARTS, run.get(6));
            }
            times.set(i, patient < run.get(2 + (arm & 1)) ? Draw.time(run.get(0), run.get(1) + arm / 2, arm & 1, patient, design) : -NEVER);
        }
    }
    // end::draw[]

    /** Sorts each arm by time, by merging. The sign says censored, so it does not count. */
    static void sort(KernelContext context, IntArray run, FloatArray times, FloatArray other, IntArray done, int most, int arms) {
        int arm = context.globalIdx;
        if (arm < arms) {
            int base = arm * most;
            for (int width = 1; width < most; width *= 4) {
                merge(times, other, base, width, most);
                merge(other, times, base, width * 2, most);
            }
            done.set(arm * PARTS + 1, run.get(6));
        }
    }

    private static void merge(FloatArray from, FloatArray to, int base, int width, int most) {
        int left = 0;
        int right = width;
        int start = 0;
        for (int i = 0; i < most; i++) {
            if (i == start + 2 * width) {
                start = i;
                left = i;
                right = i + width;
            }
            int middle = TornadoMath.min(start + width, most);
            int stop = TornadoMath.min(start + 2 * width, most);
            float a = left < middle ? from.get(base + left) : 2 * NEVER;
            float b = right < stop ? from.get(base + right) : 2 * NEVER;
            if (TornadoMath.abs(a) <= TornadoMath.abs(b)) {
                to.set(base + i, a);
                left++;
            } else {
                to.set(base + i, b);
                right++;
            }
        }
    }

    /** Keeps the events, with one over the number at risk as weight, and a table of how many come before each small step of time. */
    static void prepare(KernelContext context, IntArray run, FloatArray times, FloatArray event, FloatArray weight, IntArray table, FloatArray facts, FloatArray marks, IntArray done, int most, int arms) {
        int arm = context.globalIdx;
        if (arm < arms) {
            int base = arm * most;
            int people = run.get(2 + (arm & 1));
            float end = TornadoMath.abs(times.get(base + people - Smoother.LEFT));
            int events = 0;
            int within = 0;
            int entry = 0;
            for (int i = 0; i < people; i++) {
                float t = times.get(base + i);
                if (t > 0) {
                    event.set(base + events, t);
                    weight.set(base + events, 1f / (people - i));
                    float place = t / end * most;
                    while (entry < most && entry <= place) {
                        table.set(base + entry, events);
                        entry++;
                    }
                    events++;
                    within += t <= end ? 1 : 0;
                }
            }
            while (entry < most) {
                table.set(base + entry, events);
                entry++;
            }
            for (int i = 0; i < MARKS; i++) {
                int risk = (i + 1) * run.get(5);
                marks.set(arm * MARKS + i, risk <= people ? TornadoMath.abs(times.get(base + people - risk)) : -1f);
            }
            facts.set(arm * FACTS, end);
            facts.set(arm * FACTS + 1, end / (8 * TornadoMath.pow(TornadoMath.max(events, 1), 0.2f)));
            facts.set(arm * FACTS + 2, events);
            facts.set(arm * FACTS + 3, within);
            done.set(arm * PARTS + 2, run.get(6));
        }
    }

    /** Events before this time, or a few less: the first that need a look. */
    private static int before(IntArray table, int base, float time, float end, int most) {
        int entry = (int) (time / end * most) - 1;
        return entry < 0 ? 0 : table.get(base + TornadoMath.min(entry, most - 1));
    }

    // tag::hazard[]
    /** As Smoother.hazard: the events around x, each weighted by its distance. */
    private static float hazard(FloatArray event, FloatArray weight, IntArray table, int base, int most, float end, int events, int within, float x, float width) {
        boolean left = x >= 0 && x < width;
        boolean right = !left && (x < 0 || x > end - width);
        float q = left ? x / width : right ? (end - x) / width : 1f;
        int last = left ? events : within;
        float sign = right ? -1f : 1f;
        float a = 1 - 2 * q;
        float b = (3 * q * q - 2 * q + 1) * 0.5f;
        float per = 1 / width;
        float sum = 0;
        int i = before(table, base, x - width, end, most);
        float z = 2;
        while (i < last && z >= -1) {
            z = (x - event.get(base + i)) * per;
            if (z >= -1 && z <= 1) {
                float s = sign * z;
                sum += (s + 1) * (s * a + b) * weight.get(base + i);
            }
            i++;
        }
        float p = (1 + q) * (1 + q);
        return width > 0 ? TornadoMath.max(0f, 12 / (p * p) * sum * per) : 0f;
    }
    // end::hazard[]

    static void choose(KernelContext context, IntArray run, FloatArray event, FloatArray weight, IntArray table, FloatArray facts, FloatArray chosen, IntArray done, int most, int size) {
        int i = context.globalIdx;
        if (i < size) {
            int arm = i / Smoother.CHOICES;
            int point = i - arm * Smoother.CHOICES;
            int base = arm * most;
            int people = run.get(2 + (arm & 1));
            float end = facts.get(arm * FACTS);
            float pilot = facts.get(arm * FACTS + 1);
            int events = (int) facts.get(arm * FACTS + 2);
            int within = (int) facts.get(arm * FACTS + 3);
            float x = point == Smoother.CHOICES - 1 ? end : point * (end / (Smoother.CHOICES - 1));
            float here = hazard(event, weight, table, base, most, end, events, within, x, pilot);
            float best = 20 * pilot;
            float least = NEVER;
            for (int j = 0; j < Smoother.WIDTHS; j++) {
                float width = j == Smoother.WIDTHS - 1 ? 20 * pilot : 0.2f * pilot + j * ((20 * pilot - 0.2f * pilot) / (Smoother.WIDTHS - 1));
                boolean left = x < width;
                boolean right = x > end - width;
                float q = left ? x / width : right ? (end - x) / width : 1f;
                float from = left || !right ? -1f : -q;
                float to = left ? q : 1f;
                float step = (to - from) / (Smoother.NODES - 1);
                float sign = right ? -1f : 1f;
                float a = 1 - 2 * q;
                float b = (3 * q * q - 2 * q + 1) * 0.5f;
                float p = (1 + q) * (1 + q);
                float c = 12 / (p * p);
                float mean = 0;
                float square = 0;
                float first = 0;
                for (int node = 0; node < Smoother.NODES; node++) {
                    float y = node == Smoother.NODES - 1 ? to : from + node * step;
                    float v = run.get(4) == 1 ? TornadoMath.max(0f, x - width * y) : x - width * y; // see Fast.clean
                    float z = sign * y;
                    float k = c * (z + 1) * (a * z + b);
                    float part = (node == 0 || node == Smoother.NODES - 1 ? 0.5f : 1f) * step * k * hazard(event, weight, table, base, most, end, events, within, v, pilot);
                    int passed = before(table, base, v, end, most);
                    while (passed < events && event.get(base + passed) <= v) {
                        passed++;
                    }
                    first = node % (Smoother.NODES / 2) == 0 ? TornadoMath.max(first, TornadoMath.abs(part)) : first;
                    mean += part;
                    square += part * k / (1 - passed / (people + 1f));
                }
                float bias = first < NOTHING ? -here : mean - here;
                float error = (first < NOTHING ? 0f : square / (people * width)) + bias * bias;
                if (error > 0 && error < least) {
                    least = error;
                    best = width;
                }
            }
            chosen.set(i, best);
            if (point == Smoother.CHOICES - 1) {
                done.set(arm * PARTS + 3, run.get(6));
            }
        }
    }

    static void curve(KernelContext context, IntArray run, FloatArray event, FloatArray weight, IntArray table, FloatArray facts, FloatArray chosen, FloatArray curves, IntArray done, int most, int size) {
        int i = context.globalIdx;
        if (i < size) {
            int arm = i / Smoother.POINTS;
            int point = i - arm * Smoother.POINTS;
            float end = facts.get(arm * FACTS);
            float x = point == Smoother.POINTS - 1 ? end : point * (end / (Smoother.POINTS - 1));
            float width = 5 * facts.get(arm * FACTS + 1);
            boolean left = x < width;
            boolean right = !left && x > end - width;
            float q = left ? x / width : right ? (end - x) / width : 1f;
            float sign = right ? -1f : 1f;
            float a = 1 - 2 * q;
            float b = (3 * q * q - 2 * q + 1) * 0.5f;
            float sum = 0;
            float all = 0;
            for (int j = 0; j < Smoother.CHOICES; j++) {
                float at = j == Smoother.CHOICES - 1 ? end : j * (end / (Smoother.CHOICES - 1));
                float z = (x - at) / width;
                if (z >= -1 && z <= 1) {
                    float k = (sign * z + 1) * (sign * z * a + b);
                    sum += k * chosen.get(arm * Smoother.CHOICES + j);
                    all += k;
                }
            }
            curves.set(i, hazard(event, weight, table, arm * most, most, end, (int) facts.get(arm * FACTS + 2), (int) facts.get(arm * FACTS + 3), x, sum / all));
            if (point == Smoother.POINTS - 1) {
                done.set(arm * PARTS + 4, run.get(6));
            }
        }
    }

    // tag::cross[]
    /** Of the times compared, the share at which the treated arm is at or above the control arm, and the first of them or -1. */
    static void cross(KernelContext context, IntArray run, FloatArray design, FloatArray facts, FloatArray curves, FloatArray above, IntArray done, int trials) {
        int trial = context.globalIdx;
        if (trial < trials) {
            float step = design.get(2 * Draw.EACH + 1);
            float end = facts.get(2 * trial * FACTS);
            float end2 = facts.get((2 * trial + 1) * FACTS);
            float shared = TornadoMath.min(end, end2);
            int times = (int) (shared / step) + 1;
            int count = 0;
            float first = -1;
            for (int i = 0; i < times; i++) {
                float control = read(curves, 2 * trial, i * step / end);
                float treated = read(curves, 2 * trial + 1, i * step / end2);
                first = control <= treated && count == 0 ? i * step : first;
                count += control <= treated ? 1 : 0;
            }
            above.set(2 * trial, count / (float) times);
            above.set(2 * trial + 1, first);
            done.set(2 * trial * PARTS + 5, run.get(6));
            done.set((2 * trial + 1) * PARTS + 5, run.get(6));
        }
    }
    // end::cross[]

    private static float read(FloatArray curves, int arm, float share) {
        float place = share * (Smoother.POINTS - 1);
        int i = TornadoMath.min((int) place, Smoother.POINTS - 2);
        float a = curves.get(arm * Smoother.POINTS + i);
        float b = curves.get(arm * Smoother.POINTS + i + 1);
        return a + (place - i) * (b - a);
    }
}
