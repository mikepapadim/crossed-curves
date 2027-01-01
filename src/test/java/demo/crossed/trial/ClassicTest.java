package demo.crossed.trial;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;

import org.junit.jupiter.api.Test;

/** Against the package survival of R: reference/classic.R. Half of the 60 trials have many ties. */
class ClassicTest {

    record Data(double[][] time, int[][] event) {
    }

    private static Map<Integer, Data> trials() throws IOException {
        try (var in = new BufferedReader(new InputStreamReader(new GZIPInputStream(ClassicTest.class.getResourceAsStream("/classic/trials.csv.gz"))))) {
            return in.lines().skip(1).map(l -> l.split(",")).collect(Collectors.groupingBy(c -> Integer.parseInt(c[0]), Collectors.collectingAndThen(Collectors.toList(), rows -> {
                var time = new double[2][];
                var event = new int[2][];
                for (int arm = 0; arm < 2; arm++) {
                    String name = String.valueOf(arm);
                    time[arm] = rows.stream().filter(c -> c[3].equals(name)).mapToDouble(c -> Double.parseDouble(c[1])).toArray();
                    event[arm] = rows.stream().filter(c -> c[3].equals(name)).mapToInt(c -> Integer.parseInt(c[2])).toArray();
                }
                return new Data(time, event);
            })));
        }
    }

    private static List<String> answers(String name) throws IOException {
        try (var in = new BufferedReader(new InputStreamReader(ClassicTest.class.getResourceAsStream("/classic/" + name)))) {
            return in.lines().skip(1).toList();
        }
    }

    /** Hazards in steps with one ratio: as a Poisson regression by glm. */
    @Test
    void stepsAsGlm() throws IOException {
        var trials = trials();
        List<String> answers = answers("steps.csv");
        for (int i = 0; i < answers.size(); i++) {
            double[] theirs = Arrays.stream(answers.get(i).split(",")).mapToDouble(Double::parseDouble).toArray();
            Data data = trials.get(i + 1);
            Fit.Free fit = Fit.Free.of(data.time, data.event, new double[] {0, theirs[0], theirs[1], theirs[2]});
            for (int k = 0; k < 4; k++) {
                assertEquals(1, fit.steps().hazard()[k] / theirs[3 + k], 1e-6);
            }
            assertEquals(1, fit.ratio() / theirs[7], 1e-6);
        }
    }

    @Test
    void sameAsSurvival() throws IOException {
        var trials = trials();
        List<String> answers = answers("answers.csv");
        double[] worst = new double[11];
        for (int i = 0; i < answers.size(); i++) {
            Classic c = Classic.of(trials.get(i + 1).time, trials.get(i + 1).event);
            Double[] ours = {c.ratio(), c.low(), c.high(), c.logRank(), c.proportional(), c.arms()[0].mean(), c.arms()[1].mean(), c.arms()[0].error(), c.arms()[1].error(), c.arms()[0].median(), c.arms()[1].median()};
            String[] theirs = answers.get(i).split(",");
            for (int k = 0; k < ours.length; k++) {
                if (theirs[k].equals("NA")) {
                    assertEquals(null, ours[k]);
                } else {
                    worst[k] = Math.max(worst[k], Math.abs(ours[k] / Double.parseDouble(theirs[k]) - 1));
                }
            }
        }
        System.out.println("largest relative differences: " + java.util.Arrays.toString(worst));
        for (double w : worst) {
            assertTrue(w < 1e-6);
        }
    }

    /** The level of the tests without an effect, and the power of the log-rank test beside the formula of Schoenfeld (1981). */
    @Test
    void powerAsExpected() {
        Power none = Power.of(Design.proportional(200, 200, 1.2, 30, 1, 3, 60, 80, 0.1), 2, 0, 20_000);
        System.out.println("no effect: " + none);
        assertEquals(0.025, none.logRank(), 0.005);
        assertEquals(0.025, none.harm(), 0.005);
        assertEquals(0.025, none.mean(), 0.005);
        assertEquals(0.05, none.changing(), 0.007);
        Power some = Power.of(Design.proportional(200, 200, 1.2, 30, 0.75, 3, 60, 80, 0.1), 2, 0, 20_000);
        System.out.println("ratio 0.75: " + some);
        double z = -Math.log(0.75) * Math.sqrt(some.events() / 4) - 1.959964;
        double formula = z > 0 ? 1 - Classic.tail(z * z) / 2 : Classic.tail(z * z) / 2;
        assertEquals(formula, some.logRank(), 0.02);
        assertEquals(0.05, some.changing(), 0.007);
    }
}
