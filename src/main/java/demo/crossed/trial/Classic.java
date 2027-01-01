package demo.crossed.trial;

import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * What one looks at beside the smoothed hazards: Kaplan-Meier curves, the Cox model with one hazard ratio and Efron's
 * ties, the log-rank test, the test of proportional hazards of Grambsch and Therneau (1994) as a score test, with time
 * measured by 1 - Kaplan-Meier, and the restricted mean survival time. Compared with the package survival of R.
 *
 * @param ratio hazard ratio of the Cox model, with its 95 % interval
 * @param logRank p value of the log-rank test
 * @param proportional p value of the test of proportional hazards: small if the ratio changes with time
 * @param slope whether the ratio grows (more than 0) or falls with time
 * @param arms control and treated
 * @param until the restricted means end here: the earlier of the last times of the two arms
 * @param gain of restricted mean time by the treatment, with its 95 % interval
 */
public record Classic(double ratio, double low, double high, double logRank, double proportional, double slope, Arm[] arms, double until, double gain, double gainLow, double gainHigh, double gainP) {

    /**
     * @param time of the steps of the Kaplan-Meier curve, and the share alive after each
     * @param seen for all patients, in order, how long they were seen: gives the number at risk at any time
     * @param median time, or null if more than half are alive at the end
     * @param mean restricted mean time, and its standard error
     */
    public record Arm(double[] time, double[] alive, double[] seen, Double median, double mean, double error) {
    }

    /** Without the curves. */
    Classic small() {
        return new Classic(ratio, low, high, logRank, proportional, slope, null, until, gain, gainLow, gainHigh, gainP);
    }

    private static final double Z = 1.959963984540054;

    public static Classic of(double[][] time, int[][] event) {
        int n = time[0].length + time[1].length;
        var t = new double[n];
        var d = new int[n];
        var arm = new int[n];
        for (int a = 0, k = 0; a < 2; a++) {
            for (int i = 0; i < time[a].length; i++, k++) {
                t[k] = time[a][i];
                d[k] = event[a][i];
                arm[k] = a;
            }
        }
        int[] order = IntStream.range(0, n).boxed().sorted((a, b) -> Double.compare(t[a], t[b])).mapToInt(i -> i).toArray();
        // one entry for each time with events: at risk, and events, of each arm
        var risk = new int[n][2];
        var hits = new int[n][2];
        int times = 0;
        var left = new int[] {time[0].length, time[1].length};
        for (int i = 0; i < n;) {
            double now = t[order[i]];
            var here = left.clone();
            var happened = new int[2];
            for (; i < n && t[order[i]] == now; i++) {
                int a = arm[order[i]];
                left[a]--;
                happened[a] += d[order[i]];
            }
            if (happened[0] + happened[1] > 0) {
                risk[times] = here;
                hits[times++] = happened;
            }
        }

        double excess = 0;
        double spread = 0;
        var late = new double[times]; // 1 - Kaplan-Meier of all patients, just before each time
        double alive = 1;
        for (int k = 0; k < times; k++) {
            double all = risk[k][0] + risk[k][1];
            double dead = hits[k][0] + hits[k][1];
            late[k] = 1 - alive;
            alive *= 1 - dead / all;
            excess += hits[k][1] - dead * risk[k][1] / all;
            spread += all > 1 ? dead * (risk[k][1] / all) * (risk[k][0] / all) * (all - dead) / (all - 1) : 0;
        }

        double b = 0;
        for (int round = 0; round < 50; round++) { // Newton
            double[] s = scores(b, risk, hits, late, times);
            double move = Math.clamp(s[0] / s[2], -2, 2);
            b += move;
            if (Math.abs(move) < 1e-12) {
                break;
            }
        }
        double[] s = scores(b, risk, hits, late, times);
        double error = Math.sqrt(1 / s[2]);
        double left2 = s[4] - s[3] * s[3] / s[2];
        double until = Math.min(Arrays.stream(time[0]).max().orElse(0), Arrays.stream(time[1]).max().orElse(0));
        var arms = new Arm[] {arm(time[0], event[0], until), arm(time[1], event[1], until)};
        double gain = arms[1].mean - arms[0].mean;
        double gainError = Math.hypot(arms[0].error, arms[1].error);
        return new Classic(Math.exp(b), Math.exp(b - Z * error), Math.exp(b + Z * error), tail(excess * excess / spread), left2 > 1e-12 ? tail(s[1] * s[1] / left2) : 1, s[1], arms, until, gain, gain - Z * gainError,
                gain + Z * gainError, tail(gain * gain / (gainError * gainError)));
    }

    /** First derivatives of the partial likelihood by the log ratio and by its slope over the time scale, then the second ones. */
    private static double[] scores(double b, int[][] risk, int[][] hits, double[] late, int times) {
        var s = new double[5];
        double ratio = Math.exp(b);
        for (int k = 0; k < times; k++) {
            int dead = hits[k][0] + hits[k][1];
            double first = hits[k][1];
            double second = 0;
            for (int j = 0; j < dead; j++) { // Efron: those who die together leave bit by bit
                double gone = (double) j / dead;
                double treated = ratio * (risk[k][1] - gone * hits[k][1]);
                double share = treated / (treated + risk[k][0] - gone * hits[k][0]);
                first -= share;
                second += share * (1 - share);
            }
            s[0] += first;
            s[1] += late[k] * first;
            s[2] += second;
            s[3] += late[k] * second;
            s[4] += late[k] * late[k] * second;
        }
        return s;
    }

    private static Arm arm(double[] time, int[] event, double until) {
        int n = time.length;
        int[] order = IntStream.range(0, n).boxed().sorted((a, b) -> Double.compare(time[a], time[b])).mapToInt(i -> i).toArray();
        var at = new double[n];
        var alive = new double[n];
        var part = new double[n]; // of Greenwood's variance
        int steps = 0;
        double now = 1;
        Double median = null;
        for (int i = 0; i < n;) {
            double t = time[order[i]];
            int risk = n - i;
            int dead = 0;
            for (; i < n && time[order[i]] == t; i++) {
                dead += event[order[i]];
            }
            if (dead > 0) {
                now *= 1 - (double) dead / risk;
                at[steps] = t;
                alive[steps] = now;
                part[steps++] = risk > dead ? dead / ((double) risk * (risk - dead)) : 0;
                if (median == null && now <= 0.5 + 1e-12) {
                    median = t;
                }
            }
        }
        double area = 0; // under the curve, from the end back
        double variance = 0;
        double end = until;
        for (int k = steps - 1; k >= 0; k--) {
            if (at[k] <= until) {
                area += alive[k] * (end - at[k]);
                variance += area * area * part[k];
                end = at[k];
            }
        }
        return new Arm(Arrays.copyOf(at, steps), Arrays.copyOf(alive, steps), Arrays.stream(order).mapToDouble(i -> time[i]).toArray(), median, area + end, Math.sqrt(variance));
    }

    /** The chance that a chi-squared number with one degree of freedom is larger. */
    static double tail(double x) {
        return Double.isNaN(x) ? 1 : erfc(Math.sqrt(x / 2));
    }

    /** By its series for small x, and by its continued fraction for large x. */
    private static double erfc(double x) {
        if (x < 2) {
            double term = x;
            double sum = x;
            for (int k = 1; k < 200 && Math.abs(term) > 1e-18; k++) {
                term *= -x * x / k;
                sum += term / (2 * k + 1);
            }
            return 1 - 2 / Math.sqrt(Math.PI) * sum;
        }
        double f = x;
        for (int k = 120; k > 0; k--) {
            f = x + k / 2.0 / f;
        }
        return Math.exp(-x * x) / Math.sqrt(Math.PI) / f;
    }
}
