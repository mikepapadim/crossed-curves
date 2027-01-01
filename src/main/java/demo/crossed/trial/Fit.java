package demo.crossed.trial;

/**
 * Weibull times with proportional hazards, fitted to a trial by maximum likelihood: one shape for both arms, a scale for
 * the control arm, and the hazard ratio. The same as survreg(Surv(time, event) ~ arm) of R's survival package.
 */
public record Fit(double shape, double scale, double ratio, double low, double high) {

    /** @param d 1 for an event, 0 for censored */
    public static Fit of(double[][] t, int[][] d) {
        double most = 0;
        int events = 0;
        double logs = 0;
        for (int arm = 0; arm < t.length; arm++) {
            int here = 0;
            for (int i = 0; i < t[arm].length; i++) {
                most = Math.max(most, t[arm][i]);
                here += d[arm][i];
                logs += d[arm][i] == 1 ? Math.log(Math.max(t[arm][i], 1e-9)) : 0;
            }
            if (here == 0) {
                throw new IllegalArgumentException("Each arm needs events");
            }
            events += here;
        }
        double least = 0.02;
        double large = 50;
        for (int i = 0; i < 200; i++) { // the slope of the likelihood falls as the shape grows, so halving finds its zero
            double shape = Math.sqrt(least * large);
            double slope = events / shape + logs;
            for (int arm = 0; arm < t.length; arm++) {
                double[] sums = sums(t[arm], shape, most);
                slope -= count(d[arm]) * sums[1] / sums[0];
            }
            if (slope > 0) {
                least = shape;
            } else {
                large = shape;
            }
        }
        double shape = Math.sqrt(least * large);
        double control = count(d[0]) / sums(t[0], shape, most)[0];
        double scale = most * Math.pow(control, -1 / shape);
        double ratio = t.length < 2 ? 1 : count(d[1]) / sums(t[1], shape, most)[0] / control;
        double error = t.length < 2 ? 0 : Math.sqrt(1.0 / count(d[0]) + 1.0 / count(d[1])); // for a known shape
        return new Fit(shape, scale, ratio, ratio * Math.exp(-1.959964 * error), ratio * Math.exp(1.959964 * error));
    }

    private static int count(int[] d) {
        int n = 0;
        for (int e : d) {
            n += e;
        }
        return n;
    }

    /** Of (t / most) to the power of the shape: the sum, and the sum times log t. */
    private static double[] sums(double[] t, double shape, double most) {
        double sum = 0;
        double logs = 0;
        for (double time : t) {
            double power = Math.pow(time / most, shape);
            sum += power;
            logs += time > 0 ? power * Math.log(time) : 0;
        }
        return new double[] {sum, logs};
    }

    /**
     * Hazards in steps, the same in both arms but for one ratio: by maximum likelihood, as a Poisson regression of the
     * events in each step. The steps are cut so that each holds about as many events.
     */
    public record Free(Design.Steps steps, double ratio) {

        public static Free of(double[][] t, int[][] d) {
            double[] times = java.util.stream.IntStream.range(0, 2).boxed().flatMapToDouble(a -> java.util.stream.IntStream.range(0, t[a].length).filter(i -> d[a][i] == 1).mapToDouble(i -> t[a][i])).sorted().toArray();
            int most = Math.clamp(times.length / 15, 1, 10);
            var starts = new java.util.ArrayList<Double>(java.util.List.of(0.0));
            for (int i = 1; i < most; i++) {
                double cut = times[(int) ((long) times.length * i / most)];
                if (cut > starts.getLast() && cut < times[times.length - 1]) {
                    starts.add(cut);
                }
            }
            return of(t, d, starts.stream().mapToDouble(x -> x).toArray());
        }

        /** An event at the very time of a cut belongs to the step that ends there, as in survSplit. */
        static Free of(double[][] t, int[][] d, double[] start) {
            int n = start.length;
            var spent = new double[2][n];
            var events = new double[2][n];
            for (int arm = 0; arm < 2; arm++) {
                for (int i = 0; i < t[arm].length; i++) {
                    for (int k = 0; k < n && (k == 0 || t[arm][i] > start[k]); k++) {
                        double end = k + 1 < n ? start[k + 1] : Double.MAX_VALUE;
                        spent[arm][k] += Math.min(t[arm][i], end) - start[k];
                        events[arm][k] += t[arm][i] <= end ? d[arm][i] : 0;
                    }
                }
            }
            double treated = java.util.Arrays.stream(events[1]).sum();
            double least = 1e-4;
            double large = 1e4;
            for (int round = 0; round < 200; round++) { // expected events of the treated arm grow with the ratio
                double ratio = Math.sqrt(least * large);
                double expected = 0;
                for (int k = 0; k < n; k++) {
                    double all = spent[0][k] + ratio * spent[1][k];
                    expected += all > 0 ? (events[0][k] + events[1][k]) * ratio * spent[1][k] / all : 0;
                }
                if (expected < treated) {
                    least = ratio;
                } else {
                    large = ratio;
                }
            }
            double ratio = Math.sqrt(least * large);
            var hazard = new double[n];
            for (int k = 0; k < n; k++) {
                hazard[k] = Math.max((events[0][k] + events[1][k]) / (spent[0][k] + ratio * spent[1][k]), 1e-8);
            }
            return new Free(new Design.Steps(start, hazard), ratio);
        }
    }
}
