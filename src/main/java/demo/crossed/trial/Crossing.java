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

    static double at(Smoother.Curve curve, double time) {
        double place = time / curve.end() * (Smoother.POINTS - 1);
        int i = Math.min((int) place, Smoother.POINTS - 2);
        return curve.hazard()[i] + (place - i) * (curve.hazard()[i + 1] - curve.hazard()[i]);
    }
}
