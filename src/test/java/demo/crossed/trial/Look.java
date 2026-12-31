package demo.crossed.trial;

final class Look {
    public static void main(String[] args) throws Exception {
        int k = -1;
        for (var set : SmootherTest.sets()) {
            k++;
            var c = Smoother.smooth(SmootherTest.doubles(set.get("t")), SmootherTest.ints(set.get("d")));
            double[] b = SmootherTest.doubles(set.get("bandwidths")), h = SmootherTest.doubles(set.get("hazard")), w = SmootherTest.doubles(set.get("smoothed"));
            boolean same = true;
            for (int i = 0; i < 51; i++) same &= Math.abs(c.bandwidth()[i] / b[i] - 1) < 1e-9;
            if (!same) continue;
            for (int i = 0; i < 101; i++) if (Math.abs(c.hazard()[i] - h[i]) > 1e-9)
                System.out.printf("set %d point %d x %.4f end %.4f: hazard %.6e theirs %.6e width %.6f theirs %.6f end-width %.6f%n", k, i, c.end() * i / 100, c.end(), c.hazard()[i], h[i], c.smoothed()[i], w[i], c.end() - w[i]);
        }
    }
}
