package demo.crossed;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import demo.crossed.trial.Classic;
import demo.crossed.trial.Crossing;
import demo.crossed.trial.Design;
import demo.crossed.trial.Fit;
import demo.crossed.trial.Power;
import demo.crossed.trial.Simulation;
import demo.crossed.trial.Smoother;
import demo.crossed.trial.Spline;
import demo.crossed.trial.Summary;
import demo.crossed.trial.Trial;
import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.jboss.logging.Logger;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

@Path("/api")
public class LabApi {

    public record Status(boolean ready, String problem, String device, String release, String version, int java, long startMillis, boolean aotCache) {
    }

    /**
     * What to simulate. What is left out has the value of AstraZeneca's two-arm study.
     *
     * @param treatedPatients as many as control if left out
     * @param second share of patients with a second Weibull distribution; then the ratio must be 1, as the hazards would not be proportional
     * @param treatedShape a shape of its own for the treated arm, so that the true hazards are not proportional
     * @param first number of the first trial: with the same seed, trials 1000 to 1999 follow trials 0 to 999
     * @param interval of time for the table of errors
     * @param curves how many trials to return with their curves, at most 200
     * @param smoother muhaz (if left out) or bshazard: whose method to follow
     * @param earlyRatio hazard ratio until the time changeAt; hazardRatio holds after it. So a treatment can start to work late, or its effect can fade or reverse
     * @param starts of the steps of a hazard that is constant in steps, the first 0, at most 16; replaces shape and scale
     * @param hazards in these steps, without the treatment
     * @param observedStrength of the crossing in a real trial, from /api/trial: counts the simulated trials that cross at least as strongly
     */
    public record Request(Integer patients, Integer treatedPatients, Double shape, Double scale, Double hazardRatio, Double second, Double shape2, Double scale2,
            Double treatedShape, Double treatedScale, Double censoringShape, Double censoringScale, Double followUp, Double step,
            Integer seed, Integer first, Integer trials, Double interval, Double until, Integer curves, Double observedStrength, String smoother, Double earlyRatio, Double changeAt,
            double[] starts, double[] hazards) {

        Request() {
            this(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        }

        Design design() {
            int n = or(patients, 1000);
            int m = or(treatedPatients, n);
            double k = or(shape, 1);
            double s = or(scale, 40);
            double ratio = or(hazardRatio, 0.7);
            double mix = or(second, 0);
            double lostShape = or(censoringShape, 3);
            double lostScale = or(censoringScale, 80);
            double end = or(followUp, 1000);
            double each = or(step, 0.1);
            if (starts != null || hazards != null || changeAt != null) {
                if (mix > 0 || treatedShape != null || treatedScale != null) {
                    throw new IllegalArgumentException("Steps and a changing ratio do not work together with a mixture or a shape of its own for the treated arm");
                }
                if ((starts == null) != (hazards == null)) {
                    throw new IllegalArgumentException("A hazard in steps needs both starts and hazards");
                }
                double change = or(changeAt, 0);
                return Design.changing(n, m, k, s, starts == null ? null : new Design.Steps(starts, hazards), new Design.Effect(change > 0 ? or(earlyRatio, 1) : ratio, ratio, change), lostShape, lostScale, end, each);
            }
            if (mix > 0) {
                if (hazardRatio != null && hazardRatio != 1) {
                    throw new IllegalArgumentException("A mixture of two distributions works only with a hazard ratio of 1");
                }
                return new Design(new Design.Arm(n, k, s, mix, or(shape2, 1), or(scale2, 40)), new Design.Arm(m, k, s, mix, or(shape2, 1), or(scale2, 40)), lostShape, lostScale, end, each);
            }
            if (treatedShape != null || treatedScale != null) {
                return new Design(Design.Arm.weibull(n, k, s), Design.Arm.weibull(m, or(treatedShape, k), or(treatedScale, s)), lostShape, lostScale, end, each);
            }
            return Design.proportional(n, m, k, s, ratio, lostShape, lostScale, end, each);
        }

        boolean splines() {
            return switch (smoother == null ? "muhaz" : smoother) {
                case "muhaz" -> false;
                case "bshazard" -> true;
                default -> throw new IllegalArgumentException("The smoother must be muhaz or bshazard");
            };
        }

        static double or(Double value, double other) {
            return value == null ? other : value;
        }

        static int or(Integer value, int other) {
            return value == null ? other : value;
        }
    }

    public record Pair(float controlEnd, float[] control, float treatedEnd, float[] treated, double share) {
    }

    /** @param crossed trials whose curves cross, by the rule of the study @param low and high: 95 % interval of the rate, from the number of trials alone */
    public record Result(int trials, int crossed, double rate, double low, double high, Integer asStrong, List<Summary.Trusted> trusted, int[] shares,
            List<Summary.Band> control, List<Summary.Band> treated, List<Summary.Error> controlByTime, List<Summary.Error> controlByRisk,
            List<Summary.Error> treatedByTime, List<Summary.Error> treatedByRisk, List<Pair> curves, String device, double seconds, Request settings) {
    }

    public record Read(String[] arms, int[] patients, int[] events, double[] ends, double[][] hazards, boolean crossed, double share, double strength, Double firstTime, double[][] atRiskTimes, int[] atRisk,
            Fit fit, Classic classic, String[] allArms, String[] endpoints, String endpoint, String note, Request settings) {
    }

    /** One setting of a sweep, and what the trials at that setting did. */
    public record Point(double value, int trials, int crossed, double rate, double low, double high, Double logRank, Double changing, double seconds) {
    }

    /** How the crossing rate moves as one setting of the design changes. */
    public record Sweep(String over, List<Point> points, String device, double seconds, Request settings) {
    }

    public record Problem(String problem) {
    }

    static final String RELEASE = "1.1.0";
    private static volatile long startMillis;

    @Inject
    Lab lab;

    @ConfigProperty(name = "quarkus.http.port")
    int port;

    void started(@Observes StartupEvent event) {
        startMillis = Start.millis();
        var log = Logger.getLogger("Quarkus");
        log.infof("Quarkus %s is running on Java %d, started in %d ms", version(), Runtime.version().feature(), startMillis);
        log.infof("open http://localhost:%d", port);
    }

    private static String version() {
        return Quarkus.class.getPackage().getImplementationVersion();
    }

    @GET
    @Path("/status")
    @Operation(summary = "Whether the simulation is ready, and on which device it runs")
    public Status status() {
        return new Status(lab.ready(), lab.problem(), lab.device(), RELEASE, version(), Runtime.version().feature(), startMillis, Start.AOT_CACHE);
    }

    @POST
    @Path("/simulate")
    @Operation(summary = "Simulate trials and count how often the smoothed hazards cross", description = "The same settings and seed give the same trials.")
    public Result simulate(Request request) {
        Request r = request == null ? new Request() : request;
        Design design = r.design();
        int trials = Request.or(r.trials, 1000);
        int first = Request.or(r.first, 0);
        if (trials < 1 || trials > 1_000_000 || first < 0 || first > 1_000_000_000) {
            throw new IllegalArgumentException("Between 1 and 1,000,000 trials at a time");
        }
        double until = Request.or(r.until, Math.min(design.followUp(), 1.4 * design.censoringScale()));
        double interval = Request.or(r.interval, 6);
        if (!(until > 0) || !(interval > 0)) {
            throw new IllegalArgumentException("The interval and the end of the axis must be more than 0");
        }
        Lab.Outcome outcome = lab.simulate(design, Request.or(r.seed, 1), first, trials, interval, until, Request.or(r.observedStrength, -1), r.splines());
        Summary summary = outcome.summary();
        double[] range = Summary.interval(summary.crossed(), trials);
        var pairs = new ArrayList<Pair>();
        Simulation.Batch sample = outcome.sample();
        for (int i = 0; i < Math.min(Math.min(200, Request.or(r.curves, 0)), sample.trials()); i++) {
            pairs.add(new Pair(sample.end()[2 * i], part(sample.curves(), 2 * i), sample.end()[2 * i + 1], part(sample.curves(), 2 * i + 1), sample.share(i)));
        }
        return new Result(trials, summary.crossed(), (double) summary.crossed() / trials, range[0], range[1], r.observedStrength == null ? null : summary.atLeast(), summary.trusted(), summary.shares(),
                summary.band(0), summary.band(1), summary.byTime(0), summary.byRisk(0), summary.byTime(1), summary.byRisk(1), pairs, lab.device(), outcome.seconds(), r);
    }

    @POST
    @Path("/power")
    @Operation(summary = "Simulate trials and count what the usual tests find", description = "Takes the settings of /api/simulate. Log-rank test, restricted mean time and test of proportional hazards, each at the two-sided 5 % level. At most 100,000 trials at a time.")
    public Power power(Request request) {
        Request r = request == null ? new Request() : request;
        int trials = Request.or(r.trials, 1000);
        int first = Request.or(r.first, 0);
        if (trials < 1 || trials > 100_000 || first < 0 || first > 1_000_000_000) {
            throw new IllegalArgumentException("Between 1 and 100,000 trials at a time");
        }
        return Power.of(r.design(), Request.or(r.seed, 1), first, trials);
    }

    /**
     * The same settings with one number changed. Patients changes both arms, keeping the ratio between them; the
     * others replace the setting of the same name.
     */
    private static Request with(Request r, String over, double value) {
        return switch (over) {
            case "patients" -> {
                int n = Request.or(r.patients(), 1000);
                int m = Request.or(r.treatedPatients(), n);
                yield new Request((int) Math.round(value), (int) Math.round(value * m / (double) n), r.shape(), r.scale(), r.hazardRatio(), r.second(), r.shape2(), r.scale2(), r.treatedShape(),
                        r.treatedScale(), r.censoringShape(), r.censoringScale(), r.followUp(), r.step(), r.seed(), r.first(), r.trials(), r.interval(), r.until(), r.curves(), r.observedStrength(),
                        r.smoother(), r.earlyRatio(), r.changeAt(), r.starts(), r.hazards());
            }
            case "hazardRatio" -> new Request(r.patients(), r.treatedPatients(), r.shape(), r.scale(), value, r.second(), r.shape2(), r.scale2(), r.treatedShape(), r.treatedScale(),
                    r.censoringShape(), r.censoringScale(), r.followUp(), r.step(), r.seed(), r.first(), r.trials(), r.interval(), r.until(), r.curves(), r.observedStrength(), r.smoother(),
                    r.earlyRatio(), r.changeAt(), r.starts(), r.hazards());
            case "followUp" -> new Request(r.patients(), r.treatedPatients(), r.shape(), r.scale(), r.hazardRatio(), r.second(), r.shape2(), r.scale2(), r.treatedShape(), r.treatedScale(),
                    r.censoringShape(), r.censoringScale(), value, r.step(), r.seed(), r.first(), r.trials(), r.interval(), r.until(), r.curves(), r.observedStrength(), r.smoother(),
                    r.earlyRatio(), r.changeAt(), r.starts(), r.hazards());
            case "censoringScale" -> new Request(r.patients(), r.treatedPatients(), r.shape(), r.scale(), r.hazardRatio(), r.second(), r.shape2(), r.scale2(), r.treatedShape(), r.treatedScale(),
                    r.censoringShape(), value, r.followUp(), r.step(), r.seed(), r.first(), r.trials(), r.interval(), r.until(), r.curves(), r.observedStrength(), r.smoother(),
                    r.earlyRatio(), r.changeAt(), r.starts(), r.hazards());
            case "shape" -> new Request(r.patients(), r.treatedPatients(), value, r.scale(), r.hazardRatio(), r.second(), r.shape2(), r.scale2(), r.treatedShape(), r.treatedScale(),
                    r.censoringShape(), r.censoringScale(), r.followUp(), r.step(), r.seed(), r.first(), r.trials(), r.interval(), r.until(), r.curves(), r.observedStrength(), r.smoother(),
                    r.earlyRatio(), r.changeAt(), r.starts(), r.hazards());
            case "second" -> new Request(r.patients(), r.treatedPatients(), r.shape(), r.scale(), r.hazardRatio(), value, r.shape2(), r.scale2(), r.treatedShape(), r.treatedScale(),
                    r.censoringShape(), r.censoringScale(), r.followUp(), r.step(), r.seed(), r.first(), r.trials(), r.interval(), r.until(), r.curves(), r.observedStrength(), r.smoother(),
                    r.earlyRatio(), r.changeAt(), r.starts(), r.hazards());
            case "changeAt" -> new Request(r.patients(), r.treatedPatients(), r.shape(), r.scale(), r.hazardRatio(), r.second(), r.shape2(), r.scale2(), r.treatedShape(), r.treatedScale(),
                    r.censoringShape(), r.censoringScale(), r.followUp(), r.step(), r.seed(), r.first(), r.trials(), r.interval(), r.until(), r.curves(), r.observedStrength(), r.smoother(),
                    r.earlyRatio(), value, r.starts(), r.hazards());
            default -> throw new IllegalArgumentException("Sweep over patients, hazardRatio, followUp, censoringScale, shape, second or changeAt, not " + over);
        };
    }

    @POST
    @Path("/sweep")
    @Operation(summary = "Run the same trials at several settings, to see how the crossing rate moves",
            description = "Takes the settings of /api/simulate and changes one of them: patients, hazardRatio, followUp, censoringScale, shape, second or changeAt. Give the settings to try as "
                    + "values=100,300,1000, or as from, to and steps. At most 12 settings and 200,000 trials in all. With tests=true it also runs the log-rank test and the test of "
                    + "proportional hazards at each setting, which is slower and runs on the CPU.")
    public Sweep sweep(Request request, @QueryParam("over") String over, @QueryParam("values") String values, @QueryParam("from") Double from, @QueryParam("to") Double to,
            @QueryParam("steps") Integer steps, @QueryParam("tests") Boolean tests) {
        Request r = request == null ? new Request() : request;
        if (over == null || over.isBlank()) {
            throw new IllegalArgumentException("Say which setting to sweep over");
        }
        var asked = new ArrayList<Double>();
        if (values != null && !values.isBlank()) {
            for (String each : values.split(",")) {
                try {
                    asked.add(Double.parseDouble(each.trim()));
                } catch (NumberFormatException notANumber) {
                    throw new IllegalArgumentException("The settings are numbers separated by commas, as in values=1,0.8,0.6; \"" + each.trim() + "\" is not a number");
                }
            }
        } else if (from != null && to != null) {
            int many = steps == null ? 5 : steps;
            if (many < 2 || many > 12) {
                throw new IllegalArgumentException("Between 2 and 12 steps");
            }
            for (int i = 0; i < many; i++) {
                asked.add(from + (to - from) * i / (many - 1.0));
            }
        } else {
            throw new IllegalArgumentException("Give values, or from and to");
        }
        if (asked.isEmpty() || asked.size() > 12) {
            throw new IllegalArgumentException("Between 1 and 12 settings at a time");
        }
        for (double each : asked) {
            if (!Double.isFinite(each)) {
                throw new IllegalArgumentException("Every setting must be a number; " + each + " is not");
            }
        }
        int trials = Request.or(r.trials(), 1000);
        if (trials < 1 || (long) trials * asked.size() > 200_000) {
            throw new IllegalArgumentException("At most 200,000 trials in all; " + trials + " each over " + asked.size() + " settings is more");
        }
        long start = System.nanoTime();
        var points = new ArrayList<Point>();
        for (double value : asked) {
            Request one = with(r, over, value);
            Design design = one.design();
            double until = Request.or(one.until(), Math.min(design.followUp(), 1.4 * design.censoringScale()));
            long each = System.nanoTime();
            Lab.Outcome outcome = lab.simulate(design, Request.or(one.seed(), 1), Request.or(one.first(), 0), trials, Request.or(one.interval(), 6), until, -1, one.splines());
            int crossed = outcome.summary().crossed();
            double[] range = Summary.interval(crossed, trials);
            Power power = tests != null && tests ? Power.of(design, Request.or(one.seed(), 1), Request.or(one.first(), 0), Math.min(trials, 20_000)) : null;
            points.add(new Point(value, trials, crossed, (double) crossed / trials, range[0], range[1], power == null ? null : power.logRank(), power == null ? null : power.changing(),
                    (System.nanoTime() - each) / 1e9));
        }
        return new Sweep(over, List.copyOf(points), lab.device(), (System.nanoTime() - start) / 1e9, r);
    }

    private static float[] part(float[] curves, int arm) {
        return java.util.Arrays.copyOfRange(curves, arm * Smoother.POINTS, (arm + 1) * Smoother.POINTS);
    }

    @POST
    @Path("/trial")
    @Consumes({MediaType.TEXT_PLAIN, "text/csv"})
    @Operation(summary = "Smooth the hazards of a real trial and fit proportional hazards to it", description = "A table with the columns time, event (1 or 0) and arm, or an ADTTE data set as CSV (AVAL, CNSR, TRT01P, PARAMCD). "
            + "Nothing is stored. The settings in the answer can be sent to /api/simulate; classic holds the Cox model, the tests and the restricted means. With hazards=steps, the hazards of the simulated trials have no given shape.")
    public Read trial(String table, @QueryParam("control") String control, @QueryParam("treated") String treated, @QueryParam("endpoint") String endpoint, @QueryParam("smoother") String smoother,
            @QueryParam("hazards") String hazards) {
        Trial trial = Trial.read(table, control, treated, endpoint);
        boolean splines = "bshazard".equals(smoother);
        Smoother.Curve a = splines ? Spline.smooth(trial.time()[0], trial.event()[0]) : Smoother.smooth(trial.time()[0], trial.event()[0]);
        Smoother.Curve b = splines ? Spline.smooth(trial.time()[1], trial.event()[1]) : Smoother.smooth(trial.time()[1], trial.event()[1]);
        Fit fit = Fit.of(trial.time(), trial.event());
        Fit.Free free = "steps".equals(hazards) ? Fit.Free.of(trial.time(), trial.event()) : null;
        Design design = free == null ? trial.proportional(fit) : trial.proportional(free);
        Crossing crossing = Crossing.of(a, b, design.step());
        double strength = trial.strength(a, b, design);
        int[] atRisk = {10, 25, 50, 100, 200};
        var times = new double[2][atRisk.length];
        for (int arm = 0; arm < 2; arm++) {
            double[] sorted = trial.time()[arm].clone();
            java.util.Arrays.sort(sorted);
            for (int i = 0; i < atRisk.length; i++) {
                times[arm][i] = atRisk[i] <= sorted.length ? sorted[sorted.length - atRisk[i]] : -1;
            }
        }
        double until = 1.05 * Math.max(a.end(), b.end());
        var settings = new Request(design.control().patients(), design.treated().patients(), free == null ? fit.shape() : null, free == null ? fit.scale() : null, free == null ? fit.ratio() : free.ratio(), null, null, null, null, null, design.censoringShape(), design.censoringScale(),
                design.followUp(), design.step(), 1, 0, 1000, until / 20, until, 0, strength, splines ? "bshazard" : "muhaz", null, null,
                free == null ? null : free.steps().start(), free == null ? null : free.steps().hazard());
        return new Read(trial.arms(), new int[] {trial.time()[0].length, trial.time()[1].length}, new int[] {java.util.Arrays.stream(trial.event()[0]).sum(), java.util.Arrays.stream(trial.event()[1]).sum()},
                new double[] {a.end(), b.end()}, new double[][] {a.hazard(), b.hazard()}, crossing.crossed(), crossing.share(), strength, crossing.crossed() ? crossing.first() : null, times, atRisk, fit,
                Classic.of(trial.time(), trial.event()), trial.all().toArray(String[]::new), trial.endpoints().toArray(String[]::new), trial.endpoint(), trial.note(), settings);
    }

    /** The code that the page shows. */
    @GET
    @Path("/code")
    @Operation(hidden = true)
    public Map<String, String> code() throws IOException {
        return Map.of("draw", source("draw"), "hazard", source("hazard"), "cross", source("cross"), "spline", source("spline"));
    }

    private static String source(String part) throws IOException {
        try (var in = LabApi.class.getResourceAsStream(part.equals("spline") ? "/code/Spline.java" : "/code/Kernels.java")) {
            String source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            source = source.substring(source.indexOf('\n', source.indexOf("// tag::" + part)) + 1, source.indexOf("// end::" + part));
            return source.stripTrailing().stripIndent();
        }
    }

    @GET
    @Path("/example")
    @Produces("text/csv")
    @Operation(summary = "A simulated trial, as an example of the table for /api/trial")
    public String example() throws IOException {
        try (var in = LabApi.class.getResourceAsStream("/example.csv")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @ServerExceptionMapper
    public Response wrong(IllegalArgumentException e) {
        return Response.status(400).type(MediaType.APPLICATION_JSON).entity(new Problem(e.getMessage())).build();
    }
}
