package demo.crossed.trial;

import java.util.SplittableRandom;
import java.util.stream.IntStream;

/** Pairs of arms per second, on one thread and on all. */
final class Speed {
    public static void main(String[] args) {
        for (int people : new int[] {300, 1000}) {
            var random = new SplittableRandom(1);
            int arms = 512;
            var t = new double[arms][people];
            var d = new int[arms][people];
            for (int a = 0; a < arms; a++) {
                for (int i = 0; i < people; i++) {
                    double e = -Math.log(1 - random.nextDouble()) * (a % 2 == 0 ? 40 : 40 / 0.7);
                    double c = Math.cbrt(-Math.log(1 - random.nextDouble())) * 80;
                    t[a][i] = Math.min(e, c);
                    d[a][i] = e <= c ? 1 : 0;
                }
            }
            for (String kind : args.length > 0 ? args : new String[] {"plain", "totals", "totals and vectors"}) {
                var each = ThreadLocal.withInitial(() -> new Fast(people, kind.endsWith("vectors")));
                for (boolean all : new boolean[] {false, true}) {
                    double best = 0;
                    long stop = System.nanoTime() + 1_500_000_000L;
                    while (System.nanoTime() < stop) {
                        int n = kind.equals("plain") && !all ? 16 : arms * (all && !kind.equals("plain") ? 16 : 1);
                        long start = System.nanoTime();
                        IntStream range = IntStream.range(0, n);
                        (all ? range.parallel() : range).forEach(i -> {
                            int a = i % arms;
                            if (kind.equals("plain")) {
                                Smoother.smooth(t[a], d[a]);
                            } else {
                                each.get().smooth(t[a], d[a], people);
                            }
                        });
                        best = Math.max(best, n / 2 / ((System.nanoTime() - start) / 1e9));
                    }
                    System.out.printf("%4d patients per arm, %-18s %s: %,.0f trials a second%n", people, kind, all ? "all threads" : "one thread ", best);
                }
            }
        }
    }
}
