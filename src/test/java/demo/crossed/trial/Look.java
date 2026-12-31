package demo.crossed.trial;

final class Look {
    public static void main(String[] args) throws Exception {
        var set = SmootherTest.sets().get(0);
        double[] t = SmootherTest.doubles(set.get("t"));
        int[] d = SmootherTest.ints(set.get("d"));
        var s = Smoother.Sample.of(t, d);
        var f = new Fast(2000, false);
        f.smooth(t, d, t.length);
        double p = Smoother.pilot(s.end(), s.time().length);
        for (double x : new double[] {0, 1, 10, 30, 60}) System.out.println(x + " " + Smoother.hazard(s, x, p) + " " + f.at(x, p) + " | " + Smoother.error(s, x, 3 * p, p, Smoother.hazard(s, x, p)) + " " + f.error(x, 3 * p, f.at(x, p)));
    }
}
