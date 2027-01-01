package demo.crossed.trial;

import java.util.stream.IntStream;

import uk.ac.manchester.tornado.api.types.arrays.FloatArray;

/**
 * What the usual tests find in simulated trials of a design, each at the two-sided 5 % level. On all cores of the CPU.
 *
 * @param events on average, in both arms together
 * @param logRank share of the trials in which the log-rank test finds a difference in favour of the treated arm
 * @param mean the same, for the restricted mean time up to the earlier of the last times of the two arms
 * @param harm share in which the log-rank test finds a difference in favour of control
 * @param changing share in which the test of Grambsch and Therneau finds that the ratio changes with time
 * @param ratio the middle hazard ratio of the Cox model, and the range of nine in ten
 */
public record Power(int trials, double events, double logRank, double mean, double harm, double changing, double ratioLow, double ratio, double ratioHigh, double seconds) {

    public static Power of(Design design, int seed, int first, int trials) {
        long start = System.nanoTime();
        FloatArray numbers = FloatArray.fromArray(design.numbers());
        var found = new Classic[trials];
        var events = new int[trials];
        IntStream.range(0, trials).parallel().forEach(i -> {
            var time = new double[2][];
            var event = new int[2][];
            for (int arm = 0; arm < 2; arm++) {
                int people = (arm == 0 ? design.control() : design.treated()).patients();
                time[arm] = new double[people];
                event[arm] = new int[people];
                for (int k = 0; k < people; k++) {
                    float t = Draw.time(seed, first + i, arm, k, numbers);
                    time[arm][k] = Math.abs(t);
                    event[arm][k] = t > 0 ? 1 : 0;
                    events[i] += event[arm][k];
                }
            }
            if (java.util.Arrays.stream(event[0]).sum() > 0 && java.util.Arrays.stream(event[1]).sum() > 0) {
                found[i] = Classic.of(time, event).small();
            }
        });
        int logRank = 0;
        int mean = 0;
        int harm = 0;
        int changing = 0;
        var ratios = new double[trials];
        int known = 0;
        for (Classic c : found) {
            if (c != null) { // without events in one arm, no test finds anything
                logRank += c.logRank() < 0.05 && c.ratio() < 1 ? 1 : 0;
                harm += c.logRank() < 0.05 && c.ratio() > 1 ? 1 : 0;
                mean += c.gainP() < 0.05 && c.gain() > 0 ? 1 : 0;
                changing += c.proportional() < 0.05 ? 1 : 0;
                ratios[known++] = c.ratio();
            }
        }
        java.util.Arrays.sort(ratios, 0, known);
        double n = trials;
        int last = Math.max(known - 1, 0);
        return new Power(trials, java.util.Arrays.stream(events).sum() / n, logRank / n, mean / n, harm / n, changing / n, ratios[(int) (0.05 * last)], ratios[last / 2], ratios[(int) (0.95 * last)],
                (System.nanoTime() - start) / 1e9);
    }
}
