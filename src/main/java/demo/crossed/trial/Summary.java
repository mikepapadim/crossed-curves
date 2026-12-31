package demo.crossed.trial;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Adds up batches of trials. */
public final class Summary {

    /** Values of the curves are collected at so many times, to show between which values most of them lie. */
    public static final int GRID = 81;

    /** @param lower and upper: the interval, open at the lower end, as cut() of R @param error mean absolute error @param trials that had a curve there */
    public record Error(double lower, double upper, double error, double percent, int trials) {
    }

    /** If the curves are compared only while at least so many patients are at risk in both arms. */
    public record Trusted(int atRisk, double rate, double low, double high) {
    }

    /** The middle and the range of nine in ten curves; empty where fewer than half of the trials have a curve. */
    public record Band(double time, double truth, Double low, Double middle, Double high) {
    }

    private final Design design;
    private final Design.Arm[] arms;
    private final double interval;
    private final int riskStep;
    private final double gridEnd;
    private final float[][][] values = new float[2][GRID][0];
    private final int[][] count = new int[2][GRID];
    private final double[][][] byTime;
    private final double[][][] byRisk = new double[2][Simulation.MARKS][3];
    private final int[] trusted = new int[Simulation.MARKS + 1];
    private int trials;
    private int least = Smoother.LEFT;
    private int crossed;
    private int atLeast;
    private float[] shares = new float[0];

    /** @param interval of time for the errors; 6 in AstraZeneca's tables */
    public Summary(Design design, double interval, double gridEnd) {
        this.design = design;
        this.arms = new Design.Arm[] {design.control(), design.treated()};
        this.interval = interval;
        this.riskStep = Simulation.riskStep(design);
        this.gridEnd = gridEnd;
        byTime = new double[2][(int) Math.min(400, Math.ceil(gridEnd * 1.5 / interval)) + 1][3];
    }

    /** @param observed the strength of the crossing in a real trial, to count those that cross as strongly; or less than 0 */
    public void add(Simulation.Batch batch, double observed) {
        least = batch.fewest();
        shares = Arrays.copyOf(shares, trials + batch.trials());
        for (int i = 0; i < batch.trials(); i++) {
            crossed += batch.crossed(i) ? 1 : 0;
            atLeast += observed >= 0 && batch.strength(i) >= observed - 1e-6 ? 1 : 0;
            shares[trials + i] = batch.share(i);
            for (int k = 0; k <= Simulation.MARKS; k++) { // the first entry is the rule of the study: to the end of the curves
                float a = k == 0 ? batch.end()[2 * i] : batch.marks()[2 * i * Simulation.MARKS + k - 1];
                float b = k == 0 ? batch.end()[2 * i + 1] : batch.marks()[(2 * i + 1) * Simulation.MARKS + k - 1];
                float until = Math.min(a, b);
                trusted[k] += batch.firstTime(i) >= 0 && batch.firstTime(i) <= until ? 1 : 0;
            }
        }
        for (int arm = 0; arm < 2; arm++) {
            addArm(batch, arm);
        }
        trials += batch.trials();
    }

    private void addArm(Simulation.Batch batch, int arm) {
        for (int g = 0; g < GRID; g++) {
            values[arm][g] = Arrays.copyOf(values[arm][g], count[arm][g] + batch.trials());
        }
        var sums = new double[Math.max(byTime[arm].length, Simulation.MARKS)][2];
        for (int i = 0; i < batch.trials(); i++) {
            int row = 2 * i + arm;
            float end = batch.end()[row];
            int start = row * Smoother.POINTS;
            for (int g = 0; g < GRID; g++) {
                double place = gridEnd * g / (GRID - 1) / end * (Smoother.POINTS - 1);
                if (place <= Smoother.POINTS - 1) {
                    int at = Math.min((int) place, Smoother.POINTS - 2);
                    float a = batch.curves()[start + at];
                    values[arm][g][count[arm][g]++] = (float) (a + (place - at) * (batch.curves()[start + at + 1] - a));
                }
            }
            errors(batch, row, arm, sums, byTime[arm], false);
            errors(batch, row, arm, sums, byRisk[arm], true);
        }
    }

    /** The mean error of one curve in each interval; the tables then hold the mean of these over the trials. */
    private void errors(Simulation.Batch batch, int row, int arm, double[][] sums, double[][] table, boolean risk) {
        for (int part = 0; part < 2; part++) {
            for (double[] sum : sums) {
                Arrays.fill(sum, 0);
            }
            int bin = Simulation.MARKS - 1;
            for (int k = 1; k < Smoother.POINTS; k++) {
                double time = (double) batch.end()[row] * k / (Smoother.POINTS - 1);
                if (risk) {
                    while (bin >= 0 && (batch.marks()[row * Simulation.MARKS + bin] < 0 || batch.marks()[row * Simulation.MARKS + bin] < time)) {
                        bin--;
                    }
                } else {
                    bin = (int) Math.ceil(time / interval) - 1;
                }
                int into = risk ? bin + 1 : bin;
                if (into < 0 || into >= table.length || risk && (batch.marks()[row * Simulation.MARKS + into] < 0 || time <= batch.marks()[row * Simulation.MARKS + into])) {
                    continue;
                }
                double truth = arms[arm].hazard(time);
                double off = Math.abs(batch.curves()[row * Smoother.POINTS + k] - truth);
                sums[into][0] += part == 0 ? off : off / truth;
                sums[into][1]++;
            }
            for (int b = 0; b < table.length; b++) {
                if (sums[b][1] > 0) {
                    table[b][part] += sums[b][0] / sums[b][1];
                    table[b][2] += part;
                }
            }
        }
    }

    public int trials() {
        return trials;
    }

    public int crossed() {
        return crossed;
    }

    public int atLeast() {
        return atLeast;
    }

    /** Wilson's 95 % interval for a share. */
    public static double[] interval(int hits, int trials) {
        double z = 1.959964;
        double p = (double) hits / trials;
        double middle = (p + z * z / (2 * trials)) / (1 + z * z / trials);
        double half = z / (1 + z * z / trials) * Math.sqrt(p * (1 - p) / trials + z * z / (4.0 * trials * trials));
        return new double[] {Math.max(0, middle - half), Math.min(1, middle + half)};
    }

    public List<Trusted> trusted() {
        var list = new ArrayList<Trusted>();
        int fewest = Math.min(design.control().patients(), design.treated().patients());
        for (int k = 0; k <= Simulation.MARKS; k++) {
            int atRisk = k == 0 ? least : k * riskStep;
            if (k == 0 || atRisk > least && atRisk <= fewest) {
                double[] range = interval(trusted[k], trials);
                list.add(new Trusted(atRisk, (double) trusted[k] / trials, range[0], range[1]));
            }
        }
        return list;
    }

    public List<Band> band(int arm) {
        var list = new ArrayList<Band>();
        for (int g = 0; g < GRID; g++) {
            double time = gridEnd * g / (GRID - 1);
            float[] sorted = Arrays.copyOf(values[arm][g], count[arm][g]);
            Arrays.sort(sorted);
            boolean enough = sorted.length * 2 >= trials && sorted.length > 0;
            list.add(new Band(time, arms[arm].hazard(g == 0 ? gridEnd / 1000 : time), enough ? at(sorted, 0.05) : null, enough ? at(sorted, 0.5) : null, enough ? at(sorted, 0.95) : null));
        }
        return list;
    }

    private static Double at(float[] sorted, double share) {
        return (double) sorted[(int) Math.round(share * (sorted.length - 1))];
    }

    public List<Error> byTime(int arm) {
        var list = new ArrayList<Error>();
        for (int b = 0; b < byTime[arm].length; b++) {
            double[] sum = byTime[arm][b];
            if (sum[2] > 0) {
                list.add(new Error(b * interval, (b + 1) * interval, sum[0] / sum[2], 100 * sum[1] / sum[2], (int) sum[2]));
            }
        }
        return list;
    }

    /** By number at risk: from few to many. */
    public List<Error> byRisk(int arm) {
        var list = new ArrayList<Error>();
        for (int b = 0; b < Simulation.MARKS; b++) {
            double[] sum = byRisk[arm][b];
            if (sum[2] > 0) {
                list.add(new Error(b * riskStep, (b + 1) * riskStep, sum[0] / sum[2], 100 * sum[1] / sum[2], (int) sum[2]));
            }
        }
        return list;
    }

    /** Of the trials that cross: how many in each twentieth of the compared time. */
    public int[] shares() {
        var bins = new int[20];
        for (float share : shares) {
            if (share > 0) {
                bins[Math.min(19, (int) (share * 20))]++;
            }
        }
        return bins;
    }
}
