package demo.crossed.trial;

/**
 * What to simulate: two arms, each with a number of patients and a distribution of the time to the event, the same
 * censoring for both, and the end of follow-up.
 *
 * @param step of time at which the two curves are compared; 0.1 in AstraZeneca's study
 */
public record Design(Arm control, Arm treated, double censoringShape, double censoringScale, double followUp, double step) {

    public static final int MOST = 4096;

    /**
     * Weibull times, or a mixture of two Weibulls.
     *
     * @param second the share of patients whose times come from the second distribution, 0 for one Weibull only
     */
    public record Arm(int patients, double shape, double scale, double second, double shape2, double scale2) {

        public static Arm weibull(int patients, double shape, double scale) {
            return new Arm(patients, shape, scale, 0, 1, 1);
        }

        /** The true hazard at this time. */
        public double hazard(double time) {
            double t = Math.max(time, 1e-9);
            double alive = (1 - second) * alive(t, shape, scale);
            double alive2 = second * alive(t, shape2, scale2);
            if (!(alive + alive2 > 0)) { // so late that both are 0 in the computer
                return second > 0 && hazard(t, shape2, scale2) < hazard(t, shape, scale) ? hazard(t, shape2, scale2) : hazard(t, shape, scale);
            }
            return (alive * hazard(t, shape, scale) + alive2 * hazard(t, shape2, scale2)) / (alive + alive2);
        }

        private static double hazard(double t, double shape, double scale) {
            return shape / scale * Math.pow(t / scale, shape - 1);
        }

        private static double alive(double t, double shape, double scale) {
            return Math.exp(-Math.pow(t / scale, shape));
        }
    }

    public Design {
        check(control, "control");
        check(treated, "treated");
        positive(censoringShape, "The shape of the censoring");
        positive(censoringScale, "The scale of the censoring");
        positive(followUp, "The follow-up");
        positive(step, "The step");
    }

    /** Proportional hazards: at every time, the treated arm has this ratio times the hazard of the control arm. */
    public static Design proportional(int patients, int treated, double shape, double scale, double ratio, double censoringShape, double censoringScale, double followUp, double step) {
        positive(ratio, "The hazard ratio");
        return new Design(Arm.weibull(patients, shape, scale), Arm.weibull(treated, shape, scale * Math.pow(ratio, -1 / shape)), censoringShape, censoringScale, followUp, step);
    }

    private static void check(Arm arm, String name) {
        if (arm.patients <= Smoother.LEFT || arm.patients > MOST) {
            throw new IllegalArgumentException("The " + name + " arm needs between " + (Smoother.LEFT + 1) + " and " + MOST + " patients");
        }
        positive(arm.shape, "The shape of the " + name + " arm");
        positive(arm.scale, "The scale of the " + name + " arm");
        positive(arm.shape2, "The second shape of the " + name + " arm");
        positive(arm.scale2, "The second scale of the " + name + " arm");
        if (!(arm.second >= 0 && arm.second <= 1)) {
            throw new IllegalArgumentException("The share of the second distribution must be between 0 and 1");
        }
    }

    private static void positive(double value, String name) {
        if (!(value > 0 && value < 1e9)) {
            throw new IllegalArgumentException(name + " must be more than 0");
        }
    }

    /** For {@link Draw}: seven numbers for each arm, then the length of the follow-up and the step. */
    float[] numbers() {
        return new float[] {
                (float) control.shape, (float) control.scale, Math.round(control.second * control.patients), (float) control.shape2, (float) control.scale2, (float) censoringShape, (float) censoringScale,
                (float) treated.shape, (float) treated.scale, Math.round(treated.second * treated.patients), (float) treated.shape2, (float) treated.scale2, (float) censoringShape, (float) censoringScale,
                (float) followUp, (float) step};
    }
}
