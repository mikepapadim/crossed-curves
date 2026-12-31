package demo.crossed.trial;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

/** Compares with curves that R's muhaz made of the same data. */
class SmootherTest {

    static JsonNode sets() throws IOException {
        try (var in = SmootherTest.class.getResourceAsStream("/sets.json")) {
            return new ObjectMapper().readTree(in);
        }
    }

    static double[] doubles(JsonNode node) {
        var values = new double[node.size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = Double.parseDouble(node.get(i).asString());
        }
        return values;
    }

    static int[] ints(JsonNode node) {
        var values = new int[node.size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = node.get(i).asInt();
        }
        return values;
    }

    @Test
    void agreesWithMuhaz() throws IOException {
        int number = 0;
        int differ = 0;
        int points = 0;
        int within = 0;
        int same = 0;
        for (JsonNode set : sets()) {
            Smoother.Curve curve = Smoother.smooth(doubles(set.get("t")), ints(set.get("d")));
            double[] hazard = doubles(set.get("hazard"));
            double[] bandwidths = doubles(set.get("bandwidths"));
            int others = 0;
            for (int i = 0; i < bandwidths.length; i++) {
                others += Math.abs(curve.bandwidth()[i] / bandwidths[i] - 1) > 1e-9 ? 1 : 0;
            }
            double most = 0;
            for (int i = 0; i < hazard.length; i++) {
                double off = Math.abs(curve.hazard()[i] - hazard[i]);
                most = Math.max(most, off < 1e-15 ? 0 : off / hazard[i]);
            }
            for (int i = 0; i < hazard.length; i++) {
                points++;
                within += Math.abs(curve.hazard()[i] - hazard[i]) <= 0.01 * hazard[i] + 1e-12 ? 1 : 0;
            }
            differ += others;
            same += others == 0 ? 1 : 0;
            if (others == 0) {
                assertTrue(most < 1e-6, "set " + number + " off by " + most);
            }
            number++;
        }
        System.out.printf("%d data sets, %d with the same bandwidths everywhere; other bandwidths %d of %d; %.1f %% of the curve points within 1 %%%n", number, same,
                differ, number * Smoother.CHOICES, 100.0 * within / points);
        assertTrue(differ == 0 && within == points);
    }

    record Pairs(double[][][] time, int[][][] event, boolean[] crossed) {
    }

    static Pairs pairs() throws IOException {
        int trials = 400;
        int people = 300;
        var time = new double[trials][2][people];
        var event = new int[trials][2][people];
        var crossed = new boolean[trials];
        try (var in = new java.io.BufferedReader(new java.io.InputStreamReader(new java.util.zip.GZIPInputStream(SmootherTest.class.getResourceAsStream("/pairs.csv.gz"))))) {
            in.readLine();
            for (int i = 0; i < trials * 2 * people; i++) {
                String[] row = in.readLine().split(",");
                int trial = Integer.parseInt(row[0]) - 1;
                int arm = Integer.parseInt(row[1]);
                time[trial][arm][i % people] = Double.parseDouble(row[2]);
                event[trial][arm][i % people] = Integer.parseInt(row[3]);
                crossed[trial] = row[4].equals("1");
            }
        }
        return new Pairs(time, event, crossed);
    }

    @Test
    void crossesWhereMuhazCrosses() throws IOException {
        Pairs pairs = pairs();
        double[][][] time = pairs.time();
        int[][][] event = pairs.event();
        boolean[] crossed = pairs.crossed();
        int trials = time.length;
        int[] counts = java.util.stream.IntStream.range(0, trials).parallel().mapToObj(i -> {
            boolean mine = Crossing.of(Smoother.smooth(time[i][0], event[i][0]), Smoother.smooth(time[i][1], event[i][1])).crossed();
            return new int[] {mine == crossed[i] ? 1 : 0, mine ? 1 : 0, crossed[i] ? 1 : 0};
        }).reduce(new int[3], (a, b) -> new int[] {a[0] + b[0], a[1] + b[1], a[2] + b[2]});
        System.out.printf("%d trials: %d with the same answer; crossed %d here, %d in R%n", trials, counts[0], counts[1], counts[2]);
        assertTrue(counts[0] == trials);
    }

    @Test
    void fastVersionsGiveTheSame() throws IOException {
        for (boolean vectors : new boolean[] {false, true}) {
            var fast = new Fast(2000, vectors);
            int number = 0;
            for (JsonNode set : sets()) {
                double[] t = doubles(set.get("t"));
                int[] d = ints(set.get("d"));
                Smoother.Curve plain = Smoother.smooth(t, d);
                fast.smooth(t, d, t.length);
                for (int i = 0; i < Smoother.CHOICES; i++) {
                    assertTrue(plain.bandwidth()[i] == fast.bandwidth[i], "vectors " + vectors + ", set " + number + ", bandwidth " + i + ": " + plain.bandwidth()[i] + ", " + fast.bandwidth[i]);
                }
                for (int i = 0; i < Smoother.POINTS; i++) {
                    assertTrue(Math.abs(plain.hazard()[i] - fast.hazard[i]) < 1e-9 * (1 + plain.hazard()[i]), "vectors " + vectors + ", set " + number + ", point " + i);
                }
                number++;
            }
        }
    }
}
