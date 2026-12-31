package demo.crossed.trial;

import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.function.DoubleUnaryOperator;
import java.util.stream.IntStream;

import ai.beestream.jitnn.Grad;
import ai.beestream.jitnn.Tensor;
import ai.beestream.jitnn.nn.Linear;
import ai.beestream.jitnn.nn.Module;
import ai.beestream.jitnn.nn.optim.Adam;

/**
 * An experiment: can a network that has seen millions of simulated arms, with their true hazards, smooth better than the
 * two methods of the study? It is judged on shapes that it never saw. Run its main method.
 */
final class Learn {

    static final int BINS = 40;
    static final int INPUTS = 3 * BINS + 1;
    static final int FINE = 400;

    /** Hazard on a fine grid of time from 0 to 1, up to a factor. */
    static double[] shape(int kind, SplittableRandom r) {
        double k = Math.exp(r.nextDouble(Math.log(0.5), Math.log(3.5)));
        double k2 = Math.exp(r.nextDouble(Math.log(0.7), Math.log(4)));
        double s = r.nextDouble(0.3, 1.2);
        double s2 = r.nextDouble(0.15, 1.2);
        double p = r.nextDouble(0.1, 0.9);
        double c = r.nextDouble(0.1, 0.8);
        double jump = Math.exp(r.nextDouble(-1.2, 1.2));
        double width = r.nextDouble(0.02, 0.3);
        double low = r.nextDouble(0.05, 0.4);
        DoubleUnaryOperator h = switch (kind) {
            case 0 -> t -> 1;
            case 1 -> t -> k * Math.pow(t / s, k - 1) / s;
            case 2 -> t -> {
                double a = p * Math.exp(-Math.pow(t / s, k));
                double b = (1 - p) * Math.exp(-Math.pow(t / s2, k2));
                return (a * k / s * Math.pow(t / s, k - 1) + b * k2 / s2 * Math.pow(t / s2, k2 - 1)) / (a + b + 1e-300);
            };
            case 3 -> t -> Math.exp(Math.log(jump) / (1 + Math.exp(-(t - c) / width)));
            case 7 -> wander(r);
            // never seen in training
            case 4 -> t -> k2 / s * Math.pow(t / s, k2 - 1) / (1 + Math.pow(t / s, k2)); // log-logistic: up and down
            case 5 -> t -> low + Math.exp(-t / width * 2) + p * 2 * t * t * t; // bathtub
            default -> t -> t < c ? 1 : jump < 1 ? Math.min(jump, 0.6) : Math.max(jump, 1.6); // a sudden step
        };
        var x = new double[FINE];
        double sum = 0;
        for (int i = 0; i < FINE; i++) {
            x[i] = Math.clamp(h.applyAsDouble((i + 0.5) / FINE), 1e-3, 1e3);
            sum += x[i] / FINE;
        }
        for (int i = 0; i < FINE; i++) {
            x[i] /= sum;
        }
        return x;
    }

    /** Any smooth curve: a line in the logarithm through a few random points. */
    static DoubleUnaryOperator wander(SplittableRandom r) {
        int points = r.nextInt(3, 9);
        double size = r.nextDouble(0.1, 1.2);
        var y = new double[points];
        for (int i = 1; i < points; i++) {
            y[i] = y[i - 1] + r.nextGaussian() * size;
        }
        return t -> {
            double place = t * (points - 1);
            int j = Math.min((int) place, points - 2);
            return Math.exp(y[j] + (place - j) * (y[j + 1] - y[j]));
        };
    }

    /** One arm: sorted times, events, and the hazard that made them. */
    record Arm(double[] time, int[] event, double[] hazard, double end) {
        double truth(double t) {
            return hazard[Math.min(FINE - 1, (int) (t * FINE))];
        }
    }

    static Arm draw(double[] hazard, int people, double lostScale, SplittableRandom r) {
        var total = new double[FINE + 1];
        for (int i = 0; i < FINE; i++) {
            total[i + 1] = total[i] + hazard[i] / FINE;
        }
        var keys = new double[people];
        for (int i = 0; i < people; i++) {
            double need = -Math.log(1 - r.nextDouble());
            double t = 2;
            if (need < total[FINE]) {
                int at = Arrays.binarySearch(total, need);
                at = at < 0 ? -at - 2 : at;
                t = (at + (need - total[at]) / (total[at + 1] - total[at])) / FINE;
            }
            double lost = Math.min(lostScale * Math.cbrt(-Math.log(1 - r.nextDouble())), 1 - 1e-6 * r.nextDouble());
            keys[i] = t <= lost ? t : -lost;
        }
        double[] sorted = Arrays.stream(keys).boxed().sorted((a, b) -> Double.compare(Math.abs(a), Math.abs(b))).mapToDouble(x -> x).toArray();
        return new Arm(Arrays.stream(sorted).map(Math::abs).toArray(), Arrays.stream(sorted).mapToInt(x -> x > 0 ? 1 : 0).toArray(), hazard, Math.abs(sorted[people - Smoother.LEFT]));
    }

    static double[] scaled(double[] shape, double factor) {
        return Arrays.stream(shape).map(x -> x * factor).toArray();
    }

    static Arm any(SplittableRandom r) {
        while (true) {
            int people = (int) Math.exp(r.nextDouble(Math.log(50), Math.log(2000)));
            Arm arm = draw(scaled(shape(r.nextInt(3) == 0 ? r.nextInt(4) : 7, r), r.nextDouble(0.7, 3)), people, r.nextDouble(0.5, 1.5), r);
            if (Arrays.stream(arm.event).sum() >= 15 && arm.end > 0.05) {
                return arm;
            }
        }
    }

    /** What the network sees; returns the plain rate, by which its answer is multiplied. */
    static double look(Arm arm, float[] into, int at) {
        var events = new double[BINS];
        var spent = new double[BINS];
        int n = arm.time.length;
        double all = 0;
        double under = 0;
        for (int i = 0; i < n; i++) {
            double t = Math.min(arm.time[i], arm.end);
            double place = t / arm.end * BINS;
            for (int b = 0; b < BINS && b < place; b++) {
                spent[b] += Math.min(place - b, 1) * arm.end / BINS;
            }
            if (arm.event[i] == 1 && arm.time[i] <= arm.end) {
                events[Math.min(BINS - 1, (int) place)]++;
                all++;
            }
            under += t;
        }
        double rate = Math.max(all, 1) / under;
        for (int b = 0; b < BINS; b++) {
            double expected = spent[b] * rate;
            into[at + 3 * b] = (float) ((events[b] - expected) / Math.sqrt(expected + 0.5));
            into[at + 3 * b + 1] = (float) (Math.log(expected + 0.1) / 2);
            into[at + 3 * b + 2] = (float) (Math.log((events[b] + 0.5) / (expected + 0.5)));
        }
        into[at + 3 * BINS] = (float) (Math.log(n) / 2 - 3);
        return rate;
    }

    static final class Net extends Module {
        final Linear a = child(new Linear(INPUTS, 384, 1));
        final Linear b = child(new Linear(384, 384, 2));
        final Linear c = child(new Linear(384, 384, 3));
        final Linear d = child(new Linear(384, BINS, 4));

        @Override
        public Tensor forward(Tensor x) {
            Tensor y = a.forward(x).relu();
            y = y.add(b.forward(y).relu());
            y = y.add(c.forward(y).relu());
            return d.forward(y);
        }
    }

    static Smoother.Curve curve(Arm arm, double rate, float[] said, int row) {
        var hazard = new double[Smoother.POINTS];
        for (int k = 0; k < hazard.length; k++) {
            double place = Math.clamp((double) k / (hazard.length - 1) * BINS - 0.5, 0, BINS - 1);
            int j = Math.min((int) place, BINS - 2);
            hazard[k] = rate * Math.exp(said[row * BINS + j] + (place - j) * (said[row * BINS + j + 1] - said[row * BINS + j]));
        }
        return new Smoother.Curve(arm.end, hazard, null, null);
    }

    /** Curves of the three for each arm: kernels, splines, network. */
    static Smoother.Curve[][] all(Arm[] arms, Net net) {
        var in = new float[arms.length * INPUTS];
        double[] rate = IntStream.range(0, arms.length).parallel().mapToDouble(i -> look(arms[i], in, i * INPUTS)).toArray();
        float[] said = Grad.inference(() -> net.forward(Tensor.of(in, arms.length, INPUTS))).toFloatArray();
        return IntStream.range(0, arms.length).parallel().mapToObj(i -> {
            Arm arm = arms[i];
            Spline.Fitted s = Spline.fitted(arm.time, arm.event);
            var h = new double[Smoother.POINTS];
            for (int k = 0; k < h.length; k++) {
                h[k] = s.hazard(arm.end * k / (h.length - 1));
            }
            return new Smoother.Curve[] {Smoother.smooth(arm.time, arm.event), new Smoother.Curve(arm.end, h, null, null), curve(arm, rate[i], said, i)};
        }).toArray(Smoother.Curve[][]::new);
    }

    public static void main(String[] args) {
        int batch = 512;
        int steps = Integer.parseInt(args.length > 0 ? args[0] : "5000");
        var net = new Net();
        var adam = new Adam(net.parameters(), 1e-3f);
        long start = System.nanoTime();
        double shown = 0;
        for (int step = 1; step <= steps; step++) {
            var in = new float[batch * INPUTS];
            var goal = new float[batch * BINS];
            int now = step;
            IntStream.range(0, batch).parallel().forEach(i -> {
                Arm arm = any(new SplittableRandom(now * 100_003L + i * 7L));
                double rate = look(arm, in, i * INPUTS);
                for (int b = 0; b < BINS; b++) {
                    goal[i * BINS + b] = (float) Math.clamp(Math.log(arm.truth((b + 0.5) / BINS * arm.end) / rate), -4, 4);
                }
            });
            adam.setLearningRate((float) (1e-3 * 0.5 * (1 + Math.cos(Math.PI * step / steps)) + 1e-6));
            Tensor off = net.forward(Tensor.of(in, batch, INPUTS)).sub(Tensor.of(goal, batch, BINS));
            Tensor loss = off.mul(off).mean();
            loss.backward();
            adam.step();
            adam.zeroGrad();
            float value = loss.item();
            shown += step % 50 == 0 ? value : 0;
            if (step % (steps / 5) == 0) {
                System.out.printf("step %d loss %.4f, %.0f s%n", step, shown / (steps / 5 / 50), (System.nanoTime() - start) / 1e9);
                shown = 0;
            }
        }
        String[] kinds = {"constant", "Weibull", "mixture", "gradual change", "NEW log-logistic", "NEW bathtub", "NEW sudden step"};
        System.out.println("mean error in % of the true hazard | same for the last fifth of the curve | kernels, splines, network");
        for (int kind = 0; kind < kinds.length; kind++) {
            for (int people : new int[] {100, 300, 1000}) {
                int trials = 500;
                int k = kind;
                Arm[] arms = IntStream.range(0, trials).parallel().mapToObj(i -> {
                    var r = new SplittableRandom(900_000_007L + k * 1_000_003L + people * 10_007L + i);
                    while (true) {
                        Arm arm = draw(scaled(shape(k, r), r.nextDouble(0.7, 3)), people, r.nextDouble(0.5, 1.5), r);
                        if (Arrays.stream(arm.event).sum() >= 15 && arm.end > 0.05) {
                            return arm;
                        }
                    }
                }).toArray(Arm[]::new);
                Smoother.Curve[][] curves = all(arms, net);
                var error = new double[2][3];
                for (int i = 0; i < trials; i++) {
                    for (int m = 0; m < 3; m++) {
                        for (int p = 1; p < 100; p++) {
                            double truth = arms[i].truth(arms[i].end * p / 100);
                            double off = Math.min(5, Math.abs(curves[i][m].hazard()[p] / truth - 1));
                            error[0][m] += off / 99 / trials;
                            error[1][m] += p >= 80 ? off / 20 / trials : 0;
                        }
                    }
                }
                System.out.printf("%-18s %5d | %5.1f %5.1f %5.1f | %5.1f %5.1f %5.1f%n", kinds[kind], people, 100 * error[0][0], 100 * error[0][1], 100 * error[0][2], 100 * error[1][0], 100 * error[1][1], 100 * error[1][2]);
            }
        }
        System.out.println("control shapes never seen | crosses in % | hazard ratio always 0.7 (wrong) | hazard ratio from 0.6 to 1.2 (right) | kernels, splines, network");
        for (int people : new int[] {100, 300, 1000}) {
            var rates = new double[2][3];
            for (int truth = 0; truth < 2; truth++) {
                int trials = 1500;
                var arms = new Arm[2 * trials];
                int which = truth;
                IntStream.range(0, trials).parallel().forEach(i -> {
                    var r = new SplittableRandom(700_000_001L + people * 10_007L + i);
                    double[] control = scaled(shape(4 + r.nextInt(3), r), r.nextDouble(1, 2.5));
                    var treated = control.clone();
                    for (int f = 0; f < FINE; f++) {
                        treated[f] *= which == 0 ? 0.7 : 0.6 * Math.pow(2, Math.min(1, (f + 0.5) / FINE / 0.7));
                    }
                    arms[2 * i] = draw(control, people, 1, r);
                    arms[2 * i + 1] = draw(treated, people, 1, r);
                });
                Smoother.Curve[][] curves = all(arms, net);
                for (int i = 0; i < trials; i++) {
                    for (int m = 0; m < 3; m++) {
                        rates[truth][m] += Crossing.of(curves[2 * i][m], curves[2 * i + 1][m], 0.001).crossed() ? 100.0 / trials : 0;
                    }
                }
            }
            System.out.printf("%5d | %5.1f %5.1f %5.1f | %5.1f %5.1f %5.1f%n", people, rates[0][0], rates[0][1], rates[0][2], rates[1][0], rates[1][1], rates[1][2]);
        }
    }
}
