package demo.crossed.trial;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.Test;

class SimulationTest {

    static Design study(int patients) {
        return Design.proportional(patients, patients, 1, 40, 0.7, 3, 80, 1000, 0.1);
    }

    private static double rate(Simulation.Batch batch) {
        int crossed = 0;
        for (int i = 0; i < batch.trials(); i++) {
            crossed += batch.crossed(i) ? 1 : 0;
        }
        return (double) crossed / batch.trials();
    }

    /** R crossed in 40.625 % and 41.6 % of 4,000 trials: reference/make.R study. The random numbers differ. */
    @Test
    void crossesAsOftenAsInR() {
        int trials = 20_000;
        double error = Math.sqrt(0.41 * 0.59 * (1.0 / 4000 + 1.0 / trials));
        double small = rate(Simulation.cpu(study(300), 1, 0, trials, false));
        double large = rate(Simulation.cpu(study(1000), 1, 0, trials, false));
        System.out.printf("crossed on the CPU: %.2f %% and %.2f %%; in R 40.63 %% and 41.60 %%; standard error %.2f %%%n", 100 * small, 100 * large, 100 * error);
        assertEquals(0.40625, small, 3 * error);
        assertEquals(0.416, large, 3 * error);
    }

    @Test
    void gpuAgreesWithCpu() {
        assumeTrue(Simulation.onGpu());
        for (boolean clean : new boolean[] {true, false})
        for (int patients : new int[] {60, 300, 1000}) {
            int trials = 2048;
            Simulation.Batch cpu = Simulation.cpu(study(patients), 7, 100, trials, clean);
            Simulation.Batch gpu = Simulation.gpu(study(patients), 7, 100, trials, clean);
            int same = 0;
            int near = 0;
            int ends = 0;
            for (int i = 0; i < trials; i++) {
                same += cpu.crossed(i) == gpu.crossed(i) ? 1 : 0;
            }
            for (int i = 0; i < cpu.end().length; i++) {
                ends += Math.abs(cpu.end()[i] / gpu.end()[i] - 1) < 1e-5 ? 1 : 0;
            }
            for (int i = 0; i < cpu.curves().length; i++) {
                near += Math.abs(cpu.curves()[i] - gpu.curves()[i]) <= 0.001f * cpu.curves()[i] + 1e-6f ? 1 : 0;
            }
            System.out.printf((clean ? "clean, " : "") + "%d patients: %d of %d trials with the same answer, crossed %.2f %% on the CPU and %.2f %% on the GPU, %.2f %% of the points within 0.1 %%, %d of %d ends%n", patients, same,
                    trials, 100 * rate(cpu), 100 * rate(gpu), 100.0 * near / cpu.curves().length, ends, 2 * trials);
            assertTrue(clean ? same == trials : same >= 0.97 * trials);
        }
    }

    /** Hazards in steps, and a ratio that changes: the times must have the distribution that was asked for, on every device. */
    @Test
    void drawsStepsAndChanges() {
        var steps = new Design.Steps(new double[] {0, 5, 12, 30}, new double[] {0.05, 0.01, 0.06, 0.02});
        for (Design design : new Design[] {
                Design.changing(1000, 1000, 1, 1, steps, new Design.Effect(1.4, 0.5, 9), 3, 1e6, 1e6, 0.1),
                Design.changing(1000, 1000, 1.5, 30, null, new Design.Effect(1, 0.6, 12), 3, 1e6, 1e6, 0.1)}) {
            var numbers = uk.ac.manchester.tornado.api.types.arrays.FloatArray.fromArray(design.numbers());
            int n = 200_000;
            for (int arm = 0; arm < 2; arm++) {
                Design.Arm a = arm == 0 ? design.control() : design.treated();
                var times = new double[n];
                for (int i = 0; i < n; i++) {
                    times[i] = Math.abs(Draw.time(4, i / 1000, arm, i % 1000, numbers));
                }
                for (double t : new double[] {3, 5, 9, 11, 20, 40, 80}) {
                    double sum = 0; // the cumulative hazard, from the true hazards that the page shows
                    for (int k = 0; k < 20_000; k++) {
                        sum += a.hazard((k + 0.5) * t / 20_000) * t / 20_000;
                    }
                    double alive = Math.exp(-sum);
                    double found = java.util.Arrays.stream(times).filter(x -> x > t).count() / (double) n;
                    assertEquals(alive, found, 4.5 * Math.sqrt(alive * (1 - alive) / n) + 1e-5);
                }
            }
            if (Simulation.onGpu()) {
                Simulation.Batch cpu = Simulation.cpu(design, 7, 0, 1024, true);
                Simulation.Batch gpu = Simulation.run(design, 7, 0, 1024);
                int same = 0;
                for (int i = 0; i < 1024; i++) {
                    same += cpu.crossed(i) == gpu.crossed(i) ? 1 : 0;
                }
                System.out.printf("steps and changes: %d of 1024 trials with the same answer, %.1f %% cross%n", same, 100 * rate(gpu));
                assertTrue(same >= 1022);
            }
        }
    }

    /** In parts, trials are the same as all at once. */
    @Test
    void partsMakeAWhole() {
        Simulation.Batch all = Simulation.run(study(60), 3, 10, 700);
        Simulation.Batch parts = Simulation.Batch.of(java.util.List.of(Simulation.run(study(60), 3, 10, 300), Simulation.run(study(60), 3, 310, 400)));
        assertEquals(700, parts.trials());
        for (int i = 0; i < 700; i++) {
            assertEquals(all.share(i), parts.share(i));
            assertEquals(all.strength(i), parts.strength(i));
        }
    }

    /** A batch that the GPU did not finish is never used: it is repeated, and then the CPU does it. */
    @Test
    void repeatsWhatTheGpuLeft() {
        assumeTrue(Simulation.onGpu());
        Simulation.Batch right = Simulation.run(study(60), 3, 0, 200);
        for (int times = 1; times <= 2; times++) {
            int before = Simulation.failed();
            Simulation.breaking = times;
            Simulation.Batch batch = Simulation.run(study(60), 3, 0, 200);
            assertEquals(times, Simulation.failed() - before);
            assertEquals(0, Simulation.breaking);
            for (int i = 0; i < 200; i++) {
                assertEquals(right.crossed(i), batch.crossed(i));
            }
        }
    }
}
