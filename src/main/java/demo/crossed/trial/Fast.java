package demo.crossed.trial;

import java.lang.management.ManagementFactory;
import java.util.Arrays;

import com.sun.management.HotSpotDiagnosticMXBean;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/**
 * The same as {@link Smoother}, much faster, for the CPU. Two ideas: kernels are polynomials of degree 2, so sums over the
 * events in a window come from running totals instead of a loop; and the points of an integral are computed several at a
 * time with the Vector API. One object belongs to one thread.
 */
public final class Fast {

    private static final VectorSpecies<Double> D = DoubleVector.SPECIES_PREFERRED;
    private static final int LANES = D.length();
    private static final int PADDED = D.loopBound(Smoother.NODES + LANES - 1);

    /** Entries of the table for each patient. */
    private static final int TABLE = 4;

    /** The Graal compiler does not turn the Vector API into vector instructions, and then it is far slower than plain code. */
    public static final boolean VECTORS = LANES > 1 && !graal();

    private final boolean vectors;
    /** For comparisons with the GPU: ends every integral at time 0 exactly, where muhaz can end a hair below it by rounding. */
    boolean clean;
    private final int most;
    private final long[] order;
    private final double[] time;
    /** Totals over the events before each one: of the weights, of weight times time, and of weight times time squared. */
    private final double[] w0;
    private final double[] w1;
    private final double[] w2;
    /** For small steps of time, the events before each. */
    private final int[] table;
    private final double[] share = new double[PADDED];
    private final double[] number = new double[PADDED];
    private final double[] sum0 = new double[PADDED];
    private final double[] sum1 = new double[PADDED];
    private final double[] sum2 = new double[PADDED];
    private final double[] passed = new double[PADDED];
    private final double[] nodes = new double[PADDED];
    private final double[] parts = new double[PADDED];
    private double end;
    private double pilot;
    private double perTime;
    private int people;
    private int events;
    private int within;
    private int steps;

    public final double[] bandwidth = new double[Smoother.CHOICES];
    public final double[] hazard = new double[Smoother.POINTS];

    public Fast(int most) {
        this(most, VECTORS);
    }

    Fast(int most, boolean vectors) {
        this.most = most;
        this.vectors = vectors;
        order = new long[most];
        time = new double[most + 1];
        w0 = new double[most + 1];
        w1 = new double[most + 1];
        w2 = new double[most + 1];
        table = new int[TABLE * most + 2];
        Arrays.setAll(number, j -> j);
        Arrays.fill(passed, 1);
        for (int j = 0; j < Smoother.NODES; j++) {
            share[j] = j == 0 || j == Smoother.NODES - 1 ? 0.5 : 1;
        }
        for (int j = Smoother.NODES; j < PADDED; j++) {
            share[j] = 0;
        }
    }

    private static boolean graal() {
        try {
            return Boolean.parseBoolean(ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class).getVMOption("UseJVMCICompiler").getValue());
        } catch (RuntimeException e) {
            return false; // no such option
        }
    }

    public double end() {
        return end;
    }

    /** The last time at which so many patients were at risk, or -1 if there never were. */
    public double lastAtRisk(int patients) {
        return patients <= people ? timeOf(order[people - patients]) : -1;
    }

    public Smoother.Curve curve() {
        return new Smoother.Curve(end, hazard.clone(), bandwidth.clone(), null);
    }

    public void smooth(double[] t, int[] d, int people) {
        prepare(t, d, people);
        for (int i = 0; i < Smoother.CHOICES; i++) {
            bandwidth[i] = choose(Smoother.point(end, i, Smoother.CHOICES));
        }
        for (int i = 0; i < Smoother.POINTS; i++) {
            double x = Smoother.point(end, i, Smoother.POINTS);
            hazard[i] = at(x, Smoother.smoothWidth(bandwidth, end, x, 5 * pilot));
        }
    }

    private void prepare(double[] t, int[] d, int people) {
        if (people <= Smoother.LEFT || people > most) {
            throw new IllegalArgumentException("Between " + (Smoother.LEFT + 1) + " and " + most + " patients are needed in each arm");
        }
        this.people = people;
        for (int i = 0; i < people; i++) {
            order[i] = (Double.doubleToRawLongBits(t[i]) << 1 | 1 - d[i]) ^ Long.MIN_VALUE; // events come first; times are not negative, so the sign bit is free
        }
        Arrays.sort(order, 0, people);
        end = timeOf(order[people - Smoother.LEFT]);
        events = 0;
        within = 0;
        for (int i = 0; i < people; i++) {
            if ((order[i] & 1) == 0) {
                double when = timeOf(order[i]);
                double weight = 1.0 / (people - i);
                time[events] = when;
                w0[events + 1] = w0[events] + weight;
                w1[events + 1] = w1[events] + weight * when;
                w2[events + 1] = w2[events] + weight * when * when;
                events++;
                within += when <= end ? 1 : 0;
            }
        }
        time[events] = Double.POSITIVE_INFINITY;
        pilot = Smoother.pilot(end, events);
        steps = TABLE * people;
        perTime = steps / end;
        int before = 0;
        for (int i = 0; i <= steps; i++) {
            while (time[before] * perTime < i) {
                before++;
            }
            table[i] = before;
        }
    }

    private static double timeOf(long entry) {
        return Double.longBitsToDouble((entry ^ Long.MIN_VALUE) >>> 1);
    }

    /** Events before this time, or up to it. */
    private int before(double v, boolean andAt) {
        if (!(v > 0)) {
            int i = 0;
            while (andAt ? time[i] <= v : time[i] < v) {
                i++;
            }
            return i;
        }
        int i = table[(int) Math.min(steps, v * perTime)];
        while (i > 0 && (andAt ? time[i - 1] > v : time[i - 1] >= v)) {
            i--;
        }
        while (andAt ? time[i] <= v : time[i] < v) {
            i++;
        }
        return i;
    }

    /** As {@link Smoother#hazard}. */
    double at(double x, double width) {
        if (!(width > 0)) {
            return 0;
        }
        boolean left = x >= 0 && x < width;
        boolean right = !left && (x < 0 || x > end - width);
        double q = left ? x / width : right ? (end - x) / width : 1;
        int last = left ? events : within;
        int from = before(x - width, false);
        int to = Math.min(last, before(x + width, true));
        if (to <= from) {
            return 0;
        }
        double sign = right ? -1 : 1;
        // kernel(q, z) = c (z + 1) (a z + b), with z = sign (x - time) / width
        double c = kernelScale(q);
        double a = 1 - 2 * q;
        double b = (3 * q * q - 2 * q + 1) / 2;
        double slope = -sign / width;
        double base = sign * x / width;
        double k0 = (base + 1) * (a * base + b);
        double k1 = slope * (2 * a * base + a + b);
        double k2 = a * slope * slope;
        double sum = k0 * (w0[to] - w0[from]) + k1 * (w1[to] - w1[from]) + k2 * (w2[to] - w2[from]);
        double value = c * sum / width;
        return value > 0 ? value : 0;
    }

    private static double kernelScale(double q) {
        double p = 1 + q;
        return 12 / (p * p * p * p);
    }

    private double choose(double x) {
        double best = 20 * pilot;
        double least = Double.POSITIVE_INFINITY;
        double here = at(x, pilot);
        for (int j = 0; j < Smoother.WIDTHS; j++) {
            double width = Smoother.width(pilot, j);
            double error = vectors ? errorVector(x, width, here) : error(x, width, here);
            if (error > 0 && error < least) {
                least = error;
                best = width;
            }
        }
        return best;
    }

    double error(double x, double width, double here) {
        boolean left = x < width;
        boolean right = x > end - width;
        double q = left ? x / width : right ? (end - x) / width : 1;
        double from = left || !right ? -1 : -q;
        double to = left ? q : 1;
        double step = (to - from) / (Smoother.NODES - 1);
        double sign = right ? -1 : 1;
        double c = kernelScale(q);
        double a = 1 - 2 * q;
        double b = (3 * q * q - 2 * q + 1) / 2;
        double mean = 0;
        double square = 0;
        double first = 0;
        for (int j = 0; j < Smoother.NODES; j++) {
            double at = j == Smoother.NODES - 1 ? to : from + j * step;
            double v = clean ? Math.max(0, x - width * at) : x - width * at;
            double z = sign * at;
            double k = c * (z + 1) * (a * z + b);
            double part = share[j] * k * at(v, pilot);
            if (j % (Smoother.NODES / 2) == 0) {
                first = Math.max(first, Math.abs(part));
            }
            mean += part;
            square += part * k / (1 - before(v, true) / (people + 1.0));
        }
        return finish(mean, square, first, step, width, here);
    }

    private double finish(double mean, double square, double first, double step, double width, double here) {
        if (first * step < Smoother.NOTHING) {
            return here * here;
        }
        double bias = mean * step - here;
        return square * step / (people * width) + bias * bias;
    }

    /**
     * The same integral, with several points at a time. Finding the events in the windows is plain code with a table; all
     * arithmetic after it is done in vectors.
     */
    private double errorVector(double x, double width, double here) {
        boolean left = x < width;
        boolean right = x > end - width;
        double q = left ? x / width : right ? (end - x) / width : 1;
        double from = left || !right ? -1 : -q;
        double to = left ? q : 1;
        double step = (to - from) / (Smoother.NODES - 1);
        double sign = right ? -1 : 1;
        double c = kernelScale(q);
        double a = 1 - 2 * q;
        double b = (3 * q * q - 2 * q + 1) / 2;
        for (int j = 0; j < Smoother.NODES; j += LANES) {
            DoubleVector.fromArray(D, number, j).mul(step).add(from).mul(-width).add(x).intoArray(nodes, j);
        }
        nodes[Smoother.NODES - 1] = clean ? Math.max(0, x - width * to) : x - width * to; // its sign matters
        double latest = end - pilot;
        for (int j = 0; j < Smoother.NODES; j++) {
            double v = nodes[j];
            int low = 0;
            if (v > pilot) {
                double start = v - pilot;
                low = table[(int) Math.min(steps, start * perTime)];
                low += time[low] < start ? 1 : 0; // most often enough, and without a jump to predict
                while (time[low] < start) {
                    low++;
                }
            }
            int middle = 0;
            if (v >= 0) {
                middle = table[(int) Math.min(steps, v * perTime)];
                middle += time[middle] <= v ? 1 : 0;
                while (time[middle] <= v) {
                    middle++;
                }
            }
            int high = within;
            if (v <= latest) {
                double stop = v + pilot;
                high = table[(int) (stop * perTime)];
                high += time[high] <= stop ? 1 : 0;
                while (time[high] <= stop) {
                    high++;
                }
            }
            high = Math.max(low, Math.min(high, events));
            sum0[j] = w0[high] - w0[low];
            sum1[j] = w1[high] - w1[low];
            sum2[j] = w2[high] - w2[low];
            passed[j] = people + 1.0 - middle;
        }
        DoubleVector means = DoubleVector.zero(D);
        DoubleVector squares = means;
        double perPilot = 1 / pilot;
        for (int j = 0; j < Smoother.NODES; j += LANES) {
            DoubleVector v = DoubleVector.fromArray(D, nodes, j);
            // the pilot estimate at v
            VectorMask<Double> early = v.compare(VectorOperators.LT, pilot).and(v.compare(VectorOperators.GE, 0));
            VectorMask<Double> late = v.compare(VectorOperators.GT, end - pilot).or(v.compare(VectorOperators.LT, 0)).andNot(early);
            DoubleVector near = DoubleVector.broadcast(D, 1).blend(v.mul(perPilot), early).blend(v.neg().add(end).mul(perPilot), late);
            DoubleVector signs = DoubleVector.broadcast(D, 1).blend(-1, late);
            DoubleVector va = near.mul(-2).add(1);
            DoubleVector vb = near.mul(3).sub(2).mul(near).add(1).mul(0.5);
            DoubleVector slope = signs.mul(-perPilot);
            DoubleVector base = signs.mul(v).mul(perPilot);
            DoubleVector k0 = base.add(1).mul(va.mul(base).add(vb));
            DoubleVector k1 = slope.mul(va.mul(base).mul(2).add(va).add(vb));
            DoubleVector k2 = va.mul(slope).mul(slope);
            DoubleVector s0 = DoubleVector.fromArray(D, sum0, j);
            DoubleVector s1 = DoubleVector.fromArray(D, sum1, j);
            DoubleVector s2 = DoubleVector.fromArray(D, sum2, j);
            DoubleVector power = near.add(1).mul(near.add(1));
            DoubleVector pilots = k0.mul(s0).add(k1.mul(s1)).add(k2.mul(s2)).mul(12 * perPilot).div(power.mul(power)).max(0);
            // times the kernel of this bandwidth
            DoubleVector z = DoubleVector.fromArray(D, number, j).mul(step).add(from).mul(sign);
            DoubleVector k = z.add(1).mul(z.mul(a).add(b)).mul(c);
            DoubleVector part = k.mul(pilots).mul(DoubleVector.fromArray(D, share, j));
            part.intoArray(parts, j);
            means = means.add(part);
            squares = squares.add(part.mul(k).div(DoubleVector.fromArray(D, passed, j)));
        }
        double first = Math.max(Math.abs(parts[0]), Math.max(Math.abs(parts[Smoother.NODES / 2]), Math.abs(parts[Smoother.NODES - 1])));
        return finish(means.reduceLanes(VectorOperators.ADD), squares.reduceLanes(VectorOperators.ADD) * (people + 1.0), first, step, width, here);
    }
}
