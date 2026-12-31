package demo.crossed.trial;

/** Trials per second on the GPU and on all cores, draws included; and what muhaz's rounding at time 0 changes. */
final class GpuSpeed {
    public static void main(String[] args) {
        if (args.length > 0) {
            for (int people : new int[] {60, 300, 1000}) {
                int n = 60_000;
                var a = Simulation.cpu(SimulationTest.study(people), 3, 0, n, true);
                var b = Simulation.cpu(SimulationTest.study(people), 3, 0, n, false);
                int x = 0, y = 0, differ = 0;
                for (int i = 0; i < n; i++) {
                    x += a.crossed(i) ? 1 : 0;
                    y += b.crossed(i) ? 1 : 0;
                    differ += a.crossed(i) != b.crossed(i) ? 1 : 0;
                }
                System.out.printf("%d patients, %d trials: crossed %.2f %% clean, %.2f %% with the rounding of muhaz; %.2f %% of the trials differ%n", people, n, 100.0 * x / n, 100.0 * y / n, 100.0 * differ / n);
            }
            return;
        }
        for (int people : new int[] {300, 1000}) {
            Design design = SimulationTest.study(people);
            for (int trials : new int[] {1024, 4096}) {
                long start = System.nanoTime();
                Simulation.gpu(design, 1, 0, trials, true);
                double first = (System.nanoTime() - start) / 1e9;
                double best = 1e9;
                for (int i = 0; i < 12; i++) {
                    start = System.nanoTime();
                    Simulation.gpu(design, 1, i * trials, trials, true);
                    best = Math.min(best, (System.nanoTime() - start) / 1e9);
                }
                System.out.printf("GPU, %d patients, %d trials at a time: first %.2f s, then %.1f ms, %,.0f trials a second%n", people, trials, first, best * 1e3, trials / best);
            }
            double best = 1e9;
            for (int i = 0; i < 12; i++) {
                long start = System.nanoTime();
                Simulation.cpu(design, 1, i * 4096, 4096, true);
                best = Math.min(best, (System.nanoTime() - start) / 1e9);
            }
            System.out.printf("CPU, %d patients, vectors %b: %,.0f trials a second%n", people, Fast.VECTORS, 4096 / best);
        }
    }
}
