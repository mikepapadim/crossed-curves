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
}
