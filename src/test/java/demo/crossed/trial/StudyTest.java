package demo.crossed.trial;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The tables of errors, the fits and the reading of a trial, against R. */
class StudyTest {

    static List<String[]> table(String name) throws IOException {
        try (var in = StudyTest.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().skip(1).map(line -> line.split(",")).toList();
        }
    }

    @Test
    void errorsAsInR() throws IOException {
        for (int kind = 0; kind < 4; kind++) {
            boolean mixed = kind % 2 == 1;
            boolean clean = kind > 1;
            var arm = mixed ? new Design.Arm(1000, 1.6, 40, 0.5, 3.5, 20) : Design.Arm.weibull(1000, 1, 40);
            var design = new Design(arm, arm, 3, 80, 1000, 0.1);
            var summary = new Summary(design, 6, 120);
            for (int i = 0; i < 4; i++) {
                summary.add(Simulation.cpu(design, 11, i * 2048, 2048, clean), -1);
            }
            int rows = 0;
            double worst = 0;
            double sum = 0;
            for (String[] row : table("/study/errors.csv")) {
                if ((row[0].equals("1")) != mixed || Integer.parseInt(row[7]) < 1000) {
                    continue;
                }
                double upper = Double.parseDouble(row[2]);
                if (mixed && row[1].equals("risk") && upper == 25) {
                    continue; // in rare trials muhaz gives a hazard of 100 and more at the last point, and so do we: no mean to compare
                }
                var errors = row[1].equals("time") ? summary.byTime(0) : summary.byRisk(0);
                var ours = errors.stream().filter(e -> e.upper() == upper).findFirst().orElseThrow();
                double z = Math.abs(ours.error() - Double.parseDouble(row[3])) / (Double.parseDouble(row[4]) * Math.sqrt(1 + 2000.0 / ours.trials()));
                double percent = Math.abs(ours.percent() - Double.parseDouble(row[5])) / (Double.parseDouble(row[6]) * Math.sqrt(1 + 2000.0 / ours.trials()));
                if (Math.max(z, percent) > 4) {
                    System.out.printf("   %s up to %s: error %.6f, in R %s; %.3f %%, in R %s%n", row[1], row[2], ours.error(), row[3], ours.percent(), row[5]);
                }
                worst = Math.max(worst, Math.max(z, percent));
                sum += z * z;
                rows++;
            }
            System.out.printf("mixed %b, clean " + clean + ": %d rows of the error tables, worst off by %.1f standard errors, typically %.2f%n", mixed, rows, worst, Math.sqrt(sum / rows));
            assertTrue(rows > 40 && worst < 4.5, "off by " + worst + " standard errors");
        }
    }

    @Test
    void fitsAsSurvreg() throws IOException {
        var trials = SmootherTest.pairs();
        List<String[]> theirs = table("/fits.csv");
        for (int i = 0; i < theirs.size(); i++) {
            Fit fit = Fit.of(trials.time()[i], trials.event()[i]);
            assertEquals(Double.parseDouble(theirs.get(i)[0]), fit.shape(), 1e-5);
            assertEquals(Double.parseDouble(theirs.get(i)[1]), fit.scale(), 1e-3);
            assertEquals(Double.parseDouble(theirs.get(i)[2]), fit.ratio(), 1e-5);
        }
    }

    @Test
    void trustedAtTheEndIsTheRuleOfTheStudy() {
        Design design = SimulationTest.study(300);
        var summary = new Summary(design, 6, 120);
        summary.add(Simulation.run(design, 5, 0, 1000), 0);
        assertEquals((double) summary.crossed() / summary.trials(), summary.trusted().getFirst().rate(), 1e-9);
        assertEquals(1000, summary.atLeast());
        summary.trusted().forEach(t -> System.out.printf("at least %d at risk: %.1f %%%n", t.atRisk(), 100 * t.rate()));
    }
}
