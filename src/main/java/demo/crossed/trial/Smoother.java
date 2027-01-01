package demo.crossed.trial;

import java.math.BigDecimal;
import java.util.Arrays;

/**
 * Smooth hazard of censored survival times: kernel estimate with boundary correction and local bandwidths, after
 * Mueller and Wang (1994). The details that the paper leaves open were chosen to agree with the results of R's muhaz.
 * This is the plain version, against which the fast ones are checked.
 */
public final class Smoother {

    /** Points where a bandwidth is chosen, bandwidths to choose from, points of the integrals, points of the curve. */
    static final int CHOICES = 51;
    static final int WIDTHS = 25; // the manual of muhaz says 21, its results show 25
    static final int NODES = 33;
    public static final int POINTS = 101;
    /** The curve ends when this many are left. */
    static final int LEFT = 10;

    /** @param end the curve has {@link #POINTS} values, evenly spaced from 0 to here */
    public record Curve(double end, double[] hazard, double[] bandwidth, double[] smoothed) {
    }

    /** Events in order of time. @param within how many of them are not after the end */
    record Sample(int people, double end, int within, double[] time, double[] weight) {
        static Sample of(double[] t, int[] d) {
            int people = t.length;
            if (people < LEFT + 1) {
                throw new IllegalArgumentException("At least " + (LEFT + 1) + " patients are needed in each arm");
            }
            var all = new Integer[people];
            Arrays.setAll(all, i -> i);
            Arrays.sort(all, (a, b) -> t[a] != t[b] ? Double.compare(t[a], t[b]) : Integer.compare(d[b], d[a]));
            double end = t[all[people - LEFT]];
            int events = 0;
            var time = new double[people];
            var weight = new double[people];
            int within = 0;
            for (int i = 0; i < people; i++) {
                if (d[all[i]] == 1) {
                    within += t[all[i]] <= end ? 1 : 0;
                    time[events] = t[all[i]];
                    weight[events++] = 1.0 / (people - i);
                }
            }
            return new Sample(people, end, within, Arrays.copyOf(time, events), Arrays.copyOf(weight, events));
        }
    }

    static final double NOTHING = 1e-13;

    private Smoother() {
    }

    static double pilot(double end, int events) {
        return end / (8 * ROOTS.computeIfAbsent(events, Smoother::root));
    }

    private static final java.util.Map<Integer, Double> ROOTS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * events to the power of 0.2, rounded correctly. The bandwidths can depend on its last digit, and Math.pow has another
     * one on a Mac now and then.
     */
    private static double root(int events) {
        double guess = StrictMath.pow(events, 0.2);
        if (events < 2) {
            return guess;
        }
        // 0.2 in the computer is a hair more than a fifth
        double more = new BigDecimal(0.2).subtract(new BigDecimal("0.2")).doubleValue();
        BigDecimal wanted = new BigDecimal(events).multiply(BigDecimal.ONE.add(new BigDecimal(5 * more * Math.log(events))));
        double best = guess;
        for (double x : new double[] {Math.nextDown(guess), Math.nextUp(guess)}) {
            if (off(x, wanted).compareTo(off(best, wanted)) < 0) {
                best = x;
            }
        }
        return best;
    }

    private static BigDecimal off(double x, BigDecimal wanted) {
        return new BigDecimal(x).pow(5).subtract(wanted).abs();
    }

    // The order of these operations matters: it decides, in the last digit, on which side of time 0 an integral ends.
    static double point(double end, int i, int points) {
        return i == points - 1 ? end : i * (end / (points - 1));
    }

    static double width(double pilot, int j) {
        double least = 0.2 * pilot;
        double most = 20 * pilot;
        return j == WIDTHS - 1 ? most : least + j * ((most - least) / (WIDTHS - 1));
    }

    /** The boundary kernel for a point that is q bandwidths away from the edge; q = 1 is Epanechnikov's. */
    static double kernel(double q, double z) {
        double a = 1 + q;
        return 12 / (a * a * a * a) * (z + 1) * (z * (1 - 2 * q) + (3 * q * q - 2 * q + 1) / 2);
    }

    /** Hazard at x with one bandwidth. Boundary kernels can give a value below 0, which becomes 0. */
    static double hazard(Sample s, double x, double width) {
        if (!(width > 0)) {
            return 0;
        }
        boolean left = x >= 0 && x < width; // a hair below 0, muhaz uses the formula of the other edge
        boolean right = !left && (x < 0 || x > s.end - width);
        double q = left ? x / width : right ? (s.end - x) / width : 1;
        double sum = 0;
        int events = left ? s.time.length : s.within; // a wide window at the left edge can reach beyond the end
        for (int i = 0; i < events; i++) {
            double z = (x - s.time[i]) / width;
            if (z >= -1 && z <= 1) {
                sum += kernel(q, right ? -z : z) * s.weight[i];
            }
        }
        return Math.max(0, sum / width);
    }

    public static Curve smooth(double[] t, int[] d) {
        return smooth(t, d, Arrays.stream(d).sum());
    }

    private static Curve smooth(double[] t, int[] d, int allEvents) {
        Sample s = Sample.of(t, d);
        double pilot = pilot(s.end, allEvents);
        var chosen = new double[CHOICES];
        for (int i = 0; i < CHOICES; i++) {
            chosen[i] = choose(s, point(s.end, i, CHOICES), pilot);
        }
        var smoothed = new double[POINTS];
        var hazard = new double[POINTS];
        for (int i = 0; i < POINTS; i++) {
            double x = point(s.end, i, POINTS);
            smoothed[i] = smoothWidth(chosen, s.end, x, 5 * pilot);
            hazard[i] = hazard(s, x, smoothed[i]);
        }
        return new Curve(s.end, hazard, chosen, smoothed);
    }

    /** The bandwidth with the least expected squared error at x, if the pilot estimate were the truth. */
    static double choose(Sample s, double x, double pilot) {
        double best = 20 * pilot;
        double least = Double.POSITIVE_INFINITY;
        double here = hazard(s, x, pilot);
        for (int j = 0; j < WIDTHS; j++) {
            double width = width(pilot, j);
            double error = error(s, x, width, pilot, here);
            if (error > 0 && error < least) { // 0 is where the integral saw no events at all
                least = error;
                best = width;
            }
        }
        return best;
    }

    static double error(Sample s, double x, double width, double pilot, double here) {
        boolean left = x < width;
        boolean right = x > s.end - width;
        double q = left ? x / width : right ? (s.end - x) / width : 1;
        double from = left || !right ? -1 : -q;
        double to = left ? q : 1;
        double step = (to - from) / (NODES - 1);
        double mean = 0;
        double square = 0;
        double first = 0; // the ends and the middle: muhaz stops there when all three are 0
        for (int j = 0; j < NODES; j++) {
            double y = j == NODES - 1 ? to : from + j * step;
            double v = x - width * y;
            double k = kernel(q, right ? -y : y); // mirrored also if both edges are near
            double part = (j == 0 || j == NODES - 1 ? 0.5 : 1) * step * k * hazard(s, v, pilot);
            if (j % (NODES / 2) == 0) {
                first = Math.max(first, Math.abs(part));
            }
            mean += part;
            square += part * k / (1 - before(s, v) / (s.people + 1.0));
        }
        if (first < NOTHING) {
            mean = 0;
            square = 0;
        }
        double bias = mean - here;
        return square / (s.people * width) + bias * bias;
    }

    /** Events up to this time. */
    private static int before(Sample s, double time) {
        int found = Arrays.binarySearch(s.time, time);
        while (found >= 0 && found + 1 < s.time.length && s.time[found + 1] == time) {
            found++;
        }
        return found >= 0 ? found + 1 : -found - 1;
    }

    static double smoothWidth(double[] chosen, double end, double x, double width) {
        boolean left = x < width;
        boolean right = !left && x > end - width;
        double q = left ? x / width : right ? (end - x) / width : 1;
        double sum = 0;
        double all = 0;
        for (int i = 0; i < CHOICES; i++) {
            double z = (x - point(end, i, CHOICES)) / width;
            if (z >= -1 && z <= 1) {
                double k = kernel(q, right ? -z : z);
                sum += k * chosen[i];
                all += k;
            }
        }
        return sum / all;
    }
}
