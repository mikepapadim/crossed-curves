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
     * @param steps a hazard in steps instead of the Weibull one, or null
     * @param effect of the treatment on these hazards
     */
    public record Arm(int patients, double shape, double scale, double second, double shape2, double scale2, Steps steps, Effect effect) {

        public Arm(int patients, double shape, double scale, double second, double shape2, double scale2) {
            this(patients, shape, scale, second, shape2, scale2, null, Effect.NONE);
        }

        public static Arm weibull(int patients, double shape, double scale) {
            return new Arm(patients, shape, scale, 0, 1, 1);
        }

        /** The true hazard at this time. */
        public double hazard(double time) {
            return (time < effect.change ? effect.early : effect.late) * untreated(time);
        }

        private double untreated(double time) {
            double t = Math.max(time, 1e-9);
            if (steps != null) {
                return steps.hazard(t);
            }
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

    /** A hazard that is constant in steps: hazard[i] from start[i] to the next start; the last one goes on. start[0] is 0. */
    public record Steps(double[] start, double[] hazard) {

        public Steps {
            if (start.length != hazard.length || start.length < 1 || start.length > Draw.STEPS || start[0] != 0) {
                throw new IllegalArgumentException("A hazard in steps needs 1 to " + Draw.STEPS + " steps, each with a start and a hazard, and the first start must be 0");
            }
            for (int i = 0; i < start.length; i++) {
                positive(hazard[i], "Each hazard");
                if (i > 0 && !(start[i] > start[i - 1] && start[i] < 1e9)) {
                    throw new IllegalArgumentException("The starts of the steps must grow");
                }
            }
        }

        double hazard(double time) {
            int i = start.length - 1;
            while (i > 0 && start[i] > time) {
                i--;
            }
            return hazard[i];
        }

        double sum(double time) {
            double sum = 0;
            for (int i = 0; i < start.length && start[i] < time; i++) {
                sum += hazard[i] * (Math.min(time, i + 1 < start.length ? start[i + 1] : time) - start[i]);
            }
            return sum;
        }
    }

    /** The hazard ratio is {@code early} until the time {@code change}, then {@code late}. */
    public record Effect(double early, double late, double change) {

        public static final Effect NONE = new Effect(1, 1, 0);

        public Effect {
            positive(early, "The early hazard ratio");
            positive(late, "The hazard ratio");
            if (!(change >= 0 && change < 1e9)) {
                throw new IllegalArgumentException("The time at which the ratio changes must be 0 or more");
            }
        }

        public boolean constant() {
            return early == late || change == 0;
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
        if (arm.second > 0 && (arm.steps != null || arm.effect != Effect.NONE)) {
            throw new IllegalArgumentException("A mixture of two distributions works only with Weibull hazards and the same hazards in both arms");
        }
        if (!(arm.second >= 0 && arm.second <= 1)) {
            throw new IllegalArgumentException("The share of the second distribution must be between 0 and 1");
        }
    }

    private static void positive(double value, String name) {
        if (!(value > 0 && value < 1e9)) {
            throw new IllegalArgumentException(name + " must be more than 0");
        }
    }

    /** The same hazards in both arms, but for the effect. Hazards in steps if they are given, else Weibull ones. */
    public static Design changing(int patients, int treated, double shape, double scale, Steps steps, Effect effect, double censoringShape, double censoringScale, double followUp, double step) {
        return new Design(new Arm(patients, shape, scale, 0, 1, 1, steps, Effect.NONE), new Arm(treated, shape, scale, 0, 1, 1, steps, effect), censoringShape, censoringScale, followUp, step);
    }

    /**
     * For {@link Draw}. For each arm: shape and scale, patients of the second distribution, its shape and scale, shape and
     * scale of the censoring; the cumulative hazard where the effect changes, the early and the late ratio; the number of
     * steps, their starts and their hazards. At the end, the length of the follow-up and the step.
     */
    float[] numbers() {
        var all = new float[2 * Draw.EACH + 2];
        for (int i = 0; i < 2; i++) {
            Arm arm = i == 0 ? control : treated;
            int at = i * Draw.EACH;
            double[] first = {arm.shape, arm.scale, Math.round(arm.second * arm.patients), arm.shape2, arm.scale2, censoringShape, censoringScale,
                    arm.effect.change == 0 ? 0 : arm.steps != null ? arm.steps.sum(arm.effect.change) : Math.pow(arm.effect.change / arm.scale, arm.shape), arm.effect.early, arm.effect.late,
                    arm.steps == null ? 0 : arm.steps.start.length};
            for (int k = 0; k < first.length; k++) {
                all[at + k] = (float) first[k];
            }
            for (int k = 0; arm.steps != null && k < arm.steps.start.length; k++) {
                all[at + first.length + k] = (float) arm.steps.start[k];
                all[at + first.length + Draw.STEPS + k] = (float) arm.steps.hazard[k];
            }
        }
        all[2 * Draw.EACH] = (float) followUp;
        all[2 * Draw.EACH + 1] = (float) step;
        return all;
    }
}
