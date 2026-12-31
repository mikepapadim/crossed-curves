package demo.crossed.trial;

/**
 * Whether two smoothed hazards cross, by the rule of AstraZeneca's simulation study: both curves are read every 0.1 units
 * of time, and they cross if the treated arm is at or above the control arm at any of these times.
 *
 * @param share of the compared times with the treated arm at or above the control arm; this measure is ours, not theirs
 * @param first of these times, or -1
 */
public record Crossing(boolean crossed, double share, double first) {

    static final double STEP = 0.1;

    public static Crossing of(Smoother.Curve control, Smoother.Curve treated) {
        return of(control, treated, STEP);
    }

    public static Crossing of(Smoother.Curve control, Smoother.Curve treated, double step) {
        double shared = Math.min(control.end(), treated.end());
        int times = 0;
        int above = 0;
        double first = -1;
        for (int i = 0; i * step <= shared; i++) {
            times++;
            if (at(control, i * step) <= at(treated, i * step)) {
                first = above == 0 ? i * step : first;
                above++;
            }
        }
        return new Crossing(above > 0, (double) above / times, first);
    }

    /**
     * How strongly two curves cross; ours too. The logarithm of the hazard ratio is read each time some more patients have
     * left, so times with many patients count more than the end with few. Its mean above 0 and its mean below 0 are both
     * large only if the treatment is clearly better at some times and clearly worse at others: the smaller one is the answer.
     *
     * @param marks for each arm, the times when 1, 2, ... steps of patients were still at risk, or -1
     */
    static double strength(double[] ends, double[][] marks, java.util.function.DoubleBinaryOperator hazard) {
        double shared = Math.min(ends[0], ends[1]);
        double better = 0;
        double worse = 0;
        int count = 0;
        for (int k = 0; k < marks[0].length; k++) {
            double time = Math.min(marks[0][k], marks[1][k]);
            if (time < 0 || time > shared) {
                continue;
            }
            double control = Math.max(hazard.applyAsDouble(0, time), 1e-12);
            double treated = Math.max(hazard.applyAsDouble(1, time), 1e-12);
            double ratio = Math.clamp(Math.log(treated / control), -2, 2);
            better += Math.max(0, -ratio);
            worse += Math.max(0, ratio);
            count++;
        }
        return count == 0 ? 0 : Math.min(better, worse) / count;
    }

    static double at(Smoother.Curve curve, double time) {
        double place = time / curve.end() * (Smoother.POINTS - 1);
        int i = Math.min((int) place, Smoother.POINTS - 2);
        return curve.hazard()[i] + (place - i) * (curve.hazard()[i + 1] - curve.hazard()[i]);
    }
}
