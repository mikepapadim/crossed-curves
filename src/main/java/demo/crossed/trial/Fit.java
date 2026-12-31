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
}
