package demo.crossed.trial;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import org.junit.jupiter.api.Test;

/** A trial from a file: what is read, what is refused, and whether the comparison says the right thing. */
class TrialTest {

    @Test
    void readsWhatRAndSpreadsheetsWrite() {
        String rows = rows(40, ",", 1);
        Trial plain = Trial.read("time,event,arm\n" + rows, null);
        Trial quoted = Trial.read("\uFEFF\"arm\";\"event\";\"time\"\r\n" + rows.lines().map(l -> l.split(",")).map(c -> "\"" + c[2] + "\";" + c[1] + ";" + c[0].replace('.', ',')).reduce("", (a, b) -> a + b + "\r\n"), null);
        assertEquals("control", plain.arms()[0]);
        assertEquals("control", quoted.arms()[0]);
        assertEquals(40, plain.time()[1].length);
        assertEquals(plain.time()[1][7], quoted.time()[1][7]);
        assertEquals("new", Trial.read("time,event,arm\n" + rows, "new").arms()[0]);
    }

    /** ADTTE: CNSR is 0 for an event, several endpoints stand in one table, and names may hold commas. */
    @Test
    void readsAdtte() {
        var text = new StringBuilder("USUBJID,PARAMCD,PARAM,AVAL,CNSR,TRT01P\n");
        for (int i = 0; i < 120; i++) {
            String arm = i % 3 == 0 ? "Placebo" : i % 3 == 1 ? "\"Drug, 10 mg\"" : "\"Drug, 20 mg\"";
            text.append("S").append(i).append(",PFS,\"Progression, or death\",").append(1 + i * 0.1).append(',').append(i % 4 == 0 ? 2 : 0).append(',').append(arm).append('\n');
            text.append("S").append(i).append(",OS,Death,").append(2 + i * 0.2).append(',').append(i % 2).append(',').append(arm).append('\n');
        }
        Trial trial = Trial.read(text.toString(), null);
        assertEquals("PFS", trial.endpoint());
        assertEquals("[Placebo, Drug, 10 mg, Drug, 20 mg]", trial.all().toString());
        assertEquals("Placebo", trial.arms()[0]);
        assertEquals("Drug, 10 mg", trial.arms()[1]);
        assertEquals(40, trial.time()[0].length);
        assertEquals(0, trial.event()[0][0]); // censored for reason 2
        assertEquals(1, trial.event()[1][0]);
        Trial other = Trial.read(text.toString(), "Drug, 10 mg", "Drug, 20 mg", "OS");
        assertEquals("Drug, 20 mg", other.arms()[1]);
        assertEquals(2.4, other.time()[1][0], 1e-9);
        assertTrue(other.note().contains("CNSR = 0 as an event"));
        assertEquals("Drug, 10 mg", Trial.read(text.toString(), null, "Placebo", null).arms()[0]);
        Trial status = Trial.read("time,status,group\n" + rows(40, ",", 2) + "3,1,new", null); // as in R's lung data
        assertEquals(40, java.util.Arrays.stream(status.event()[1]).sum());
        assertEquals(41, status.time()[1].length);
    }

    @Test
    void saysWhatIsWrong() {
        String rows = rows(40, ",", 1);
        refused("", "empty");
        refused("time,arm\n1,a", "must name the columns");
        refused("time,event,arm\n" + rows + "x,1,control", "Line 82: the time is not a number");
        refused("time,event,arm\n" + rows + "-1,1,control", "Line 82");
        refused("time,event,arm\n" + rows + "1,2,control", "must be 1");
        refused("time,event,arm\n" + rows + "1,1", "columns");
        refused("time,event,arm\n1,1,a\n2,1,b", "patients");
        refused("time,event,arm\n" + rows.replace(",1,", ",0,"), "events");
    }

    /** Trials with one hazard ratio must look common; hazards that truly cross must look uncommon, nearly always. */
    @Test
    void judges() {
        int uncommon = 0;
        int alarms = 0;
        int slight = 0;
        int trials = 200;
        for (int i = 0; i < trials; i++) {
            alarms += rarity(Design.proportional(400, 400, 1.2, 30, 0.7, 3, 60, 80, 0.1), i) < 0.05 ? 1 : 0;
            slight += rarity(new Design(Design.Arm.weibull(400, 1, 30), Design.Arm.weibull(400, 1.5, 32), 3, 60, 80, 0.1), i) < 0.05 ? 1 : 0;
            uncommon += rarity(new Design(Design.Arm.weibull(400, 0.8, 30), Design.Arm.weibull(400, 2.2, 32), 3, 60, 80, 0.1), i) < 0.05 ? 1 : 0;
        }
        System.out.printf("called uncommon, of %d trials: %d with one hazard ratio, %d with hazards that cross a little, %d that cross clearly%n", trials, alarms, slight, uncommon);
        assertTrue(alarms <= 20); // 10 expected
        assertTrue(uncommon >= 190 && slight > 3 * alarms);
    }

    private static double rarity(Design design, int number) {
        var numbers = uk.ac.manchester.tornado.api.types.arrays.FloatArray.fromArray(design.numbers());
        var text = new StringBuilder("time,event,arm\n");
        for (int arm = 0; arm < 2; arm++) {
            for (int k = 0; k < 400; k++) {
                float t = Draw.time(99, number, arm, k, numbers);
                text.append(Math.abs(t)).append(t > 0 ? ",1," : ",0,").append(arm == 0 ? "control" : "new").append('\n');
            }
        }
        Trial trial = Trial.read(text.toString(), null);
        Design like = trial.proportional(Fit.of(trial.time(), trial.event()));
        double strength = trial.strength(Smoother.smooth(trial.time()[0], trial.event()[0]), Smoother.smooth(trial.time()[1], trial.event()[1]), like);
        Simulation.Batch batch = Simulation.run(like, 1, 0, 1024);
        int much = 0;
        for (int i = 0; i < 1024; i++) {
            much += batch.strength(i) >= strength - 1e-6 ? 1 : 0;
        }
        return much / 1024.0;
    }

    private static void refused(String text, String why) {
        String said = assertThrows(IllegalArgumentException.class, () -> Trial.read(text, null)).getMessage();
        assertTrue(said.contains(why), said);
    }

    private static String rows(int people, String mark, int event) {
        var text = new StringBuilder();
        for (int i = 0; i < 2 * people; i++) {
            text.append(String.format(Locale.ROOT, "%.2f", 1 + i * 0.37)).append(mark).append(event).append(mark).append(i % 2 == 0 ? "new" : "control").append('\n');
        }
        return text.toString();
    }
}
