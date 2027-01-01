package demo.crossed.trial;

import java.util.Arrays;

import uk.ac.manchester.tornado.api.KernelContext;
import uk.ac.manchester.tornado.api.math.TornadoMath;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/**
 * The second smoother of the study: events per interval as Poisson counts, and the logarithm of the hazard as a line
 * between 31 knots whose bends are held back. How much, the data decide, in turns with the fit. Written from Rebora, Salim
 * and Reilly, "bshazard: A Flexible Tool for Nonparametric Smoothing of the Hazard Function", The R Journal 6/2, 2014.
 * When it stops was found by running the R package: as soon as 1 / lambda is less than 0.0001, or changes by less than that part.
 *
 * <p>Twice here: {@link #smooth} in 64 bits, as the paper writes it, and {@link #fit} in 32 bits for the GPU and for many
 * trials on the CPU. The second one has the bends themselves as unknowns, so that a strong penalty does not eat the digits.
 */
public final class Spline {

    static final int KNOTS = 31;
    static final double ENOUGH = 1e-4;
    static final int TURNS = 200;

    private Spline() {
    }

    /** @param values the logarithm of the hazard at the knots, from the first time to the last */
    record Fitted(double first, double last, double[] values, double phi, double freedom, int turns) {
        double hazard(double time) {
            double place = Math.clamp((time - first) / (last - first) * (KNOTS - 1), 0, KNOTS - 1);
            int j = Math.min((int) place, KNOTS - 2);
            return Math.exp(values[j] + (place - j) * (values[j + 1] - values[j]));
        }
    }

    /** The curve from 0 to the last time. Before the first time it is flat. */
    public static Smoother.Curve smooth(double[] time, int[] event) {
        Fitted fitted = fitted(time, event);
        var hazard = new double[Smoother.POINTS];
        for (int k = 0; k < hazard.length; k++) {
            hazard[k] = fitted.hazard(fitted.last * k / (hazard.length - 1));
        }
        return new Smoother.Curve(fitted.last, hazard, new double[0], new double[0]);
    }

    static Fitted fitted(double[] time, int[] event) {
        Integer[] order = new Integer[time.length];
        Arrays.setAll(order, i -> i);
        Arrays.sort(order, (a, b) -> Double.compare(time[a], time[b]));
        var at = new double[time.length];
        var spent = new double[time.length];
        var events = new double[time.length];
        int bins = 0;
        for (int i = 0; i < order.length; i++) {
            double t = time[order[i]];
            if (bins == 0 || t > at[bins - 1]) {
                at[bins] = t;
                spent[bins] = (t - (bins == 0 ? 0 : at[bins - 1])) * (order.length - i);
                bins++;
            }
            events[bins - 1] += event[order[i]];
        }
        double first = at[0];
        double last = at[bins - 1];
        double mean = 0;
        for (int i = 0; i < bins; i++) {
            mean += spent[i] > 0 ? events[i] / spent[i] / bins : 0;
        }
        var v = new double[KNOTS];
        Arrays.fill(v, Math.log(mean));
        var penalty = new double[KNOTS][KNOTS];
        double[] bend = {1, -2, 1};
        for (int k = 0; k < KNOTS - 2; k++) {
            for (int a = 0; a < 3; a++) {
                for (int b = 0; b < 3; b++) {
                    penalty[k + a][k + b] += bend[a] * bend[b];
                }
            }
        }
        double inverse = 0.1; // 1 / lambda
        for (int turn = 1;; turn++) {
            double change = 1;
            for (int step = 0; step < 100 && change > 1e-11; step++) {
                var a = new double[KNOTS][KNOTS];
                var right = new double[KNOTS];
                normal(at, spent, events, bins, first, last, v, a, right);
                solve(plus(a, penalty, 1 / inverse), right);
                change = 0;
                for (int j = 0; j < KNOTS; j++) {
                    change = Math.max(change, Math.abs(right[j] - v[j]));
                    v[j] = right[j];
                }
            }
            var a = new double[KNOTS][KNOTS];
            double[] residual = normal(at, spent, events, bins, first, last, v, a, new double[KNOTS]);
            double freedom = 0;
            for (int j = 0; j < KNOTS; j++) {
                var column = new double[KNOTS];
                for (int i = 0; i < KNOTS; i++) {
                    column[i] = a[i][j];
                }
                solve(plus(a, penalty, 1 / inverse), column);
                freedom += column[j];
            }
            double phi = (residual[1] - residual[0] * residual[0] / bins) / (bins - 1);
            double bends = 0;
            for (int k = 0; k < KNOTS - 2; k++) {
                double s = v[k + 2] - 2 * v[k + 1] + v[k];
                bends += s * s;
            }
            double next = bends / (freedom - 2) / phi;
            if (!(next >= ENOUGH) || Math.abs(next - inverse) < ENOUGH * inverse || turn == TURNS) {
                return new Fitted(first, last, v, phi, freedom, turn);
            }
            inverse = next;
        }
    }

    /** Weighted sums for the next step; returns the sum of the Pearson residuals and of their squares. */
    private static double[] normal(double[] at, double[] spent, double[] events, int bins, double first, double last, double[] v, double[][] a, double[] right) {
        var sums = new double[2];
        for (int i = 0; i < bins; i++) {
            double place = (at[i] - first) / (last - first) * (KNOTS - 1);
            int j = Math.min((int) place, KNOTS - 2);
            double f = place - j;
            double line = v[j] + f * (v[j + 1] - v[j]);
            double expected = spent[i] * Math.exp(line);
            double pull = expected * line + events[i] - expected;
            a[j][j] += expected * (1 - f) * (1 - f);
            a[j][j + 1] += expected * (1 - f) * f;
            a[j + 1][j] += expected * (1 - f) * f;
            a[j + 1][j + 1] += expected * f * f;
            right[j] += pull * (1 - f);
            right[j + 1] += pull * f;
            double e = expected > 0 ? (events[i] - expected) / Math.sqrt(expected) : 0;
            sums[0] += e;
            sums[1] += e * e;
        }
        return sums;
    }

    private static double[][] plus(double[][] a, double[][] b, double factor) {
        var sum = new double[KNOTS][KNOTS];
        for (int i = 0; i < KNOTS; i++) {
            for (int j = 0; j < KNOTS; j++) {
                sum[i][j] = a[i][j] + factor * b[i][j];
            }
        }
        return sum;
    }

    /** Cholesky; the answer replaces x. */
    private static void solve(double[][] a, double[] x) {
        for (int j = 0; j < KNOTS; j++) {
            for (int i = j; i < KNOTS; i++) {
                double sum = a[i][j];
                for (int k = 0; k < j; k++) {
                    sum -= a[i][k] * a[j][k];
                }
                a[i][j] = i == j ? Math.sqrt(sum) : sum / a[j][j];
            }
        }
        for (int i = 0; i < KNOTS; i++) {
            for (int k = 0; k < i; k++) {
                x[i] -= a[i][k] * x[k];
            }
            x[i] /= a[i][i];
        }
        for (int i = KNOTS - 1; i >= 0; i--) {
            for (int k = i + 1; k < KNOTS; k++) {
                x[i] -= a[k][i] * x[k];
            }
            x[i] /= a[i][i];
        }
    }

    // ---- 32 bits, for the GPU ----

    static void kernel(KernelContext context, IntArray run, FloatArray times, FloatArray events, FloatArray spent, FloatArray facts, FloatArray curves, IntArray done, int most, int arms) {
        int arm = context.globalIdx;
        if (arm < arms) {
            int people = run.get(2 + (arm & 1));
            intervals(times, events, spent, arm * most, people);
            fit(times, events, spent, arm * most, people, curves, arm * Smoother.POINTS);
            facts.set(arm * Kernels.FACTS, TornadoMath.abs(times.get(arm * most + people - 1)));
            done.set(arm * Kernels.PARTS + 3, run.get(6));
            done.set(arm * Kernels.PARTS + 4, run.get(6));
        }
    }

    /** Events and time spent under risk since the time before. Patients with the same time count as one interval, kept with the first of them. */
    static void intervals(FloatArray times, FloatArray events, FloatArray spent, int base, int people) {
        float before = 0;
        int lead = 0;
        float sum = 0;
        for (int i = 0; i < people; i++) {
            float signed = times.get(base + i);
            float t = TornadoMath.abs(signed);
            if (i == 0 || t > before) {
                if (i > 0) {
                    events.set(base + lead, sum);
                }
                lead = i;
                sum = 0;
                spent.set(base + i, (t - before) * (people - i));
            } else {
                spent.set(base + i, 0);
            }
            events.set(base + i, 0);
            sum += signed > 0 ? 1 : 0;
            before = t;
        }
        events.set(base + lead, sum);
    }

    // tag::spline[]
    /** Unknowns: the value at the first knot, the slope there, and the bends at the 29 inner knots. */
    static void fit(FloatArray times, FloatArray events, FloatArray spent, int base, int people, FloatArray curves, int out) {
        float[] a = new float[961]; // lower half: the matrix, then its Cholesky factor
        float[] x = new float[31];
        float[] v = new float[31];
        float[] move = new float[31];
        float[] diagonal = new float[31];
        float[] beside = new float[31];
        float[] pull = new float[31];
        float first = TornadoMath.abs(times.get(base));
        float last = TornadoMath.abs(times.get(base + people - 1));
        float scale = 30f / (last - first);
        float rate = 0;
        int bins = 0;
        for (int i = 0; i < people; i++) {
            float p = spent.get(base + i);
            if (p > 0) {
                rate += events.get(base + i) / p;
                bins++;
            }
        }
        x[0] = TornadoMath.log(TornadoMath.max(rate / bins, 1e-30f));
        for (int j = 0; j < 31; j++) {
            x[j] = j == 0 ? x[0] : 0;
            v[j] = x[0];
        }
        float inverse = 0.1f; // 1 / lambda: how freely the line may bend
        boolean more = true;
        for (int turn = 0; turn < 200 && more; turn++) {
            float lambda = 1 / inverse;
            float change = 1;
            float phi = 1;
            for (int step = 0; step < 30 && change > 0; step++) {
                for (int j = 0; j < 31; j++) {
                    diagonal[j] = 0;
                    beside[j] = 0;
                    pull[j] = 0;
                }
                float e1 = 0;
                float e2 = 0;
                for (int i = 0; i < people; i++) {
                    float p = spent.get(base + i);
                    if (p > 0) {
                        float place = (TornadoMath.abs(times.get(base + i)) - first) * scale;
                        int j = TornadoMath.min((int) place, 29);
                        float f = place - j;
                        float expected = p * TornadoMath.exp(v[j] + f * (v[j + 1] - v[j]));
                        float off = events.get(base + i) - expected;
                        diagonal[j] += expected * (1 - f) * (1 - f);
                        beside[j] += expected * (1 - f) * f;
                        diagonal[j + 1] += expected * f * f;
                        pull[j] += off * (1 - f);
                        pull[j + 1] += off * f;
                        e2 += off * off / expected;
                        e1 += off / TornadoMath.sqrt(expected);
                    }
                }
                phi = (e2 - e1 * e1 / bins) / (bins - 1);

                // the same sums for the unknowns: one column at a time, adding up from the last knot
                for (int c = 0; c < 31; c++) {
                    float sum = 0;
                    float ramp = 0;
                    float all = 0;
                    float slope = 0;
                    for (int j = 30; j >= 0; j--) {
                        float w = diagonal[j] * basis(j, c) + beside[j] * basis(j + 1, c) + (j > 0 ? beside[j - 1] * basis(j - 1, c) : 0);
                        ramp += sum; // sum over later knots i of (i - j) * w
                        sum += w;
                        if (j > 0 && j < 30 && j + 1 >= c) {
                            a[(j + 1) * 31 + c] = ramp;
                        }
                        all += w;
                        slope += w * j;
                    }
                    if (c <= 1) {
                        a[31 + c] = slope / 30;
                    }
                    if (c == 0) {
                        a[0] = all;
                    }
                }
                float sum = 0;
                float ramp = 0;
                float slope = 0;
                for (int j = 30; j >= 0; j--) {
                    ramp += sum;
                    sum += pull[j];
                    slope += pull[j] * j;
                    if (j > 0 && j < 30) {
                        move[j + 1] = ramp - lambda * x[j + 1];
                    }
                }
                move[0] = sum;
                move[1] = slope / 30;
                for (int j = 2; j < 31; j++) {
                    a[j * 31 + j] += lambda;
                }

                for (int j = 0; j < 31; j++) {
                    for (int i = j; i < 31; i++) {
                        float s = a[i * 31 + j];
                        for (int k = 0; k < j; k++) {
                            s -= a[i * 31 + k] * a[j * 31 + k];
                        }
                        a[i * 31 + j] = i == j ? TornadoMath.sqrt(TornadoMath.max(s, 1e-20f)) : s / a[j * 31 + j];
                    }
                }
                if (change > 2e-4f) {
                    for (int i = 0; i < 31; i++) {
                        float s = move[i];
                        for (int k = 0; k < i; k++) {
                            s -= a[i * 31 + k] * move[k];
                        }
                        move[i] = s / a[i * 31 + i];
                    }
                    for (int i = 30; i >= 0; i--) {
                        float s = move[i];
                        for (int k = i + 1; k < 31; k++) {
                            s -= a[k * 31 + i] * move[k];
                        }
                        move[i] = s / a[i * 31 + i];
                        x[i] += move[i];
                    }
                    change = 0;
                    float value = x[0];
                    float rise = x[1] / 30;
                    for (int j = 0; j < 31; j++) {
                        change = TornadoMath.max(change, TornadoMath.abs(value - v[j]));
                        v[j] = value;
                        value += rise;
                        rise += j < 29 ? x[j + 2] : 0;
                    }
                } else {
                    change = 0; // the last step was tiny: matrix and residuals belong to the answer
                }
            }

            // degrees of freedom beyond a straight line, from the diagonal of the inverse
            float freedom = 0;
            float bends = 0;
            for (int c = 2; c < 31; c++) {
                float squares = 0;
                for (int i = c; i < 31; i++) {
                    float s = i == c ? 1 : 0;
                    for (int k = c; k < i; k++) {
                        s -= a[i * 31 + k] * move[k];
                    }
                    move[i] = s / a[i * 31 + i];
                    squares += move[i] * move[i];
                }
                freedom += 1 - lambda * squares;
                bends += x[c] * x[c];
            }
            float next = bends / freedom / phi;
            more = next >= 1e-4f && TornadoMath.abs(next - inverse) >= 1e-4f * inverse;
            inverse = more ? next : inverse;
        }
        for (int k = 0; k < 101; k++) {
            float place = TornadoMath.min(TornadoMath.max((last * k / 100 - first) * scale, 0f), 30f);
            int j = TornadoMath.min((int) place, 29);
            curves.set(out + k, TornadoMath.exp(v[j] + (place - j) * (v[j + 1] - v[j])));
        }
    }

    private static float basis(int knot, int unknown) {
        return unknown == 0 ? 1f : unknown == 1 ? knot / 30f : TornadoMath.max(knot - unknown + 1, 0);
    }
    // end::spline[]
}
