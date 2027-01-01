package demo.crossed.trial;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Against bshazard 1.2, see reference/make.R: hazards at every time of 36 data sets. */
class SplineTest {

    @Test
    void sameAsR() throws Exception {
        JsonNode sets = new ObjectMapper().readTree(getClass().getResourceAsStream("/sets.json"));
        double worst = 0;
        for (JsonNode set : sets) {
            double[] time = numbers(set.get("t"));
            int[] event = Arrays.stream(numbers(set.get("d"))).mapToInt(x -> (int) x).toArray();
            double[] at = numbers(set.get("btime"));
            double[] hazard = numbers(set.get("bhazard"));
            Spline.Fitted fitted = Spline.fitted(time, event);
            for (int i = 0; i < at.length; i++) {
                worst = Math.max(worst, Math.abs(fitted.hazard(at[i]) / hazard[i] - 1));
            }
        }
        System.out.printf("splines against R: largest difference %.2g of the hazard%n", worst);
        assertEquals(36, sets.size());
        assertTrue(worst < 1e-3);
    }

    @Test
    void in32BitsToo() {
        for (int people : new int[] {60, 300, 1000}) {
            Design design = Design.proportional(people, people, 1.3, 40, 0.7, 3, 80, 1000, 0.1);
            int trials = 512;
            Simulation.Batch fast = Simulation.cpuSplines(design, 3, 0, trials);
            Simulation.Batch gpu = Simulation.onGpu() ? Simulation.gpu(design, 3, 0, trials, true, true) : fast;
            var numbers = uk.ac.manchester.tornado.api.types.arrays.FloatArray.fromArray(design.numbers());
            int far = 0;
            int farGpu = 0;
            int same = 0;
            int sameGpu = 0;
            for (int i = 0; i < trials; i++) {
                var pair = new Smoother.Curve[2];
                for (int arm = 0; arm < 2; arm++) {
                    var t = new double[people];
                    var d = new int[people];
                    for (int k = 0; k < people; k++) {
                        float x = Draw.time(3, i, arm, k, numbers);
                        t[k] = Math.abs(x);
                        d[k] = x > 0 ? 1 : 0;
                    }
                    pair[arm] = Spline.smooth(t, d);
                    double a = 0;
                    double b = 0;
                    for (int k = 0; k < Smoother.POINTS; k++) {
                        int at = (2 * i + arm) * Smoother.POINTS + k;
                        a = Math.max(a, Math.abs(fast.curves()[at] / pair[arm].hazard()[k] - 1));
                        b = Math.max(b, Math.abs(gpu.curves()[at] / fast.curves()[at] - 1));
                    }
                    far += a < 1e-3 ? 0 : 1;
                    farGpu += b < 1e-3 ? 0 : 1;
                }
                boolean crossed = Crossing.of(pair[0], pair[1]).crossed();
                same += crossed == fast.crossed(i) ? 1 : 0;
                sameGpu += gpu.crossed(i) == fast.crossed(i) ? 1 : 0;
            }
            System.out.printf("%d patients: of %d curves, %d in 32 bits and %d on the GPU differ by more than 0.1 %%; same answer in %d and %d of %d trials%n", people, 2 * trials, far, farGpu, same, sameGpu, trials);
            // a last digit in two times close together changes the overdispersion, and with it now and then the curve: so also without a GPU
            assertTrue(far <= 10 && same >= trials - 3);
            // Metal rounds more coarsely than CUDA
            boolean metal = Simulation.onGpu() && ai.beestream.jitnn.JitnnRuntime.onMetal();
            assertTrue(metal ? sameGpu >= trials - 20 : farGpu <= 2 * trials / 4 && sameGpu >= trials - 3);
        }
    }

    @Test
    void crossesAsOftenAsInR() throws Exception {
        for (int people : new int[] {300, 1000}) {
            double inR = 0;
            int trialsInR = 0;
            try (var lines = new java.io.BufferedReader(new java.io.InputStreamReader(getClass().getResourceAsStream("/study/study_" + people + "_1_4000.csv")))) {
                for (String line : lines.lines().skip(1).toList()) {
                    inR += Double.parseDouble(line.split(",")[3]);
                    trialsInR++;
                }
            }
            inR /= trialsInR;
            Design design = Design.proportional(people, people, 1, 40, 0.7, 3, 80, 1000, 0.1);
            int trials = Simulation.onGpu() ? 20480 : 8192;
            int crossed = 0;
            long start = System.nanoTime();
            for (int first = 0; first < trials; first += 4096) {
                Simulation.Batch batch = Simulation.run(design, 8, first, 4096, true);
                for (int i = 0; i < 4096; i++) {
                    crossed += batch.crossed(i) ? 1 : 0;
                }
            }
            double rate = (double) crossed / trials;
            double error = Math.sqrt(inR * (1 - inR) * (1.0 / trials + 1.0 / trialsInR));
            System.out.printf("%d patients, splines: %.2f %% cross, in R %.2f %%, %.1f standard errors; %.0f trials/s%n", people, 100 * rate, 100 * inR, Math.abs(rate - inR) / error, trials / ((System.nanoTime() - start) / 1e9));
            assertTrue(Math.abs(rate - inR) < 3.5 * error);
        }
        Design design = Design.proportional(300, 300, 1, 40, 0.7, 3, 80, 1000, 0.1);
        long start = System.nanoTime();
        Simulation.cpuSplines(design, 8, 0, 4096);
        System.out.printf("300 patients, splines on the CPU: %.0f trials/s%n", 4096 / ((System.nanoTime() - start) / 1e9));
    }

    private static double[] numbers(JsonNode list) {
        var x = new double[list.size()];
        for (int i = 0; i < x.length; i++) {
            x[i] = list.get(i).isNumber() ? list.get(i).asDouble() : Double.parseDouble(list.get(i).asString());
        }
        return x;
    }
}
