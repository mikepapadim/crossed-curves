package demo.crossed.trial;

import java.util.stream.IntStream;

import ai.beestream.jitnn.Backend;
import ai.beestream.jitnn.CustomOp;
import ai.beestream.jitnn.DType;
import ai.beestream.jitnn.JitnnRuntime;
import ai.beestream.jitnn.Shape;
import ai.beestream.jitnn.Tensor;
import ai.beestream.jitnn.engine.Emitter;
import uk.ac.manchester.tornado.api.types.arrays.FloatArray;
import uk.ac.manchester.tornado.api.types.arrays.IntArray;

/** Simulates trials of one design, on the GPU if there is one, else on all cores of the CPU. */
public final class Simulation {

    /**
     * Results of some trials, in order.
     *
     * @param end of the curves, for control and treated of each trial
     * @param curves {@link Smoother#POINTS} values for control and as many for treated, of each trial
     * @param above for each trial, the share of the times at which the treated arm is at or above the control arm, and the first of these times or -1
     * @param marks for each arm of each trial, {@link #MARKS} times: when 1, 2, ... times {@link #riskStep} patients were still at risk; -1 if there never were so many
     * @param fewest patients at risk where the curves end
     */
    public record Batch(int first, int trials, float[] end, float[] curves, float[] above, float[] marks, int fewest) {
        public boolean crossed(int i) {
            return above[2 * i] > 0;
        }

        public float share(int i) {
            return above[2 * i];
        }

        /** See {@link Crossing#strength}. */
        public double strength(int i) {
            var ends = new double[] {end[2 * i], end[2 * i + 1]};
            var at = new double[2][MARKS];
            for (int k = 0; k < MARKS; k++) {
                at[0][k] = marks[2 * i * MARKS + k];
                at[1][k] = marks[(2 * i + 1) * MARKS + k];
            }
            return Crossing.strength(ends, at, (arm, time) -> {
                int row = 2 * i + (int) arm;
                double place = time / end[row] * (Smoother.POINTS - 1);
                int k = Math.min((int) place, Smoother.POINTS - 2);
                double a = curves[row * Smoother.POINTS + k];
                return a + (place - k) * (curves[row * Smoother.POINTS + k + 1] - a);
            });
        }

        public float firstTime(int i) {
            return above[2 * i + 1];
        }
    }

    public static final int MARKS = Kernels.MARKS;
    /** The GPU always simulates so many trials at a time, or so many; what was not asked for is left out. */
    public static final int SHORT = 1024;
    public static final int LONG = 4096;

    /** Patients between two marks: 25 for 1,000, as in AstraZeneca's tables. */
    public static int riskStep(Design design) {
        return Math.max(5, Math.ceilDiv(Math.max(design.control().patients(), design.treated().patients()), 5 * MARKS) * 5);
    }

    private Simulation() {
    }

    /** DEVICE=cpu leaves the GPU alone. */
    private static final boolean CPU_ONLY = "cpu".equalsIgnoreCase(System.getenv("DEVICE"));

    public static boolean onGpu() {
        return !CPU_ONLY && JitnnRuntime.backend() == Backend.TORNADO;
    }

    public static Batch run(Design design, int seed, int first, int trials) {
        return run(design, seed, first, trials, false);
    }

    /** @param splines smooth as bshazard, not as muhaz */
    public static Batch run(Design design, int seed, int first, int trials, boolean splines) {
        return onGpu() ? gpu(design, seed, first, trials, true, splines) : splines ? cpuSplines(design, seed, first, trials) : cpu(design, seed, first, trials, true);
    }

    static Batch gpu(Design design, int seed, int first, int trials, boolean clean) {
        return gpu(design, seed, first, trials, clean, false);
    }

    static Batch gpu(Design design, int seed, int first, int trials, boolean clean, boolean splines) {
        int people = Math.max(design.control().patients(), design.treated().patients());
        int most = people <= 256 ? 256 : people <= 1024 ? 1024 : Design.MOST; // few sizes, so few kernels to compile
        int room = trials <= SHORT ? SHORT : Math.max(LONG, trials);
        Tensor run = Tensor.of(new int[] {seed, first, design.control().patients(), design.treated().patients(), clean ? 1 : 0, riskStep(design)}, 6);
        Tensor numbers = Tensor.of(design.numbers(), 2 * Draw.EACH + 2);
        Tensor[] out = SIMULATE.applyAll(new int[] {room, most, splines ? 1 : 0}, null, run, numbers);
        float[] facts = out[0].toFloatArray();
        var end = new float[2 * trials];
        for (int i = 0; i < end.length; i++) {
            end[i] = facts[i * Kernels.FACTS];
        }
        return new Batch(first, trials, end, out[1].toFloatArray(), out[2].toFloatArray(), out[3].toFloatArray(), splines ? 1 : Smoother.LEFT);
    }

    static Batch cpu(Design design, int seed, int first, int trials, boolean clean) {
        FloatArray numbers = FloatArray.fromArray(design.numbers());
        var end = new float[2 * trials];
        var curves = new float[2 * trials * Smoother.POINTS];
        var above = new float[2 * trials];
        var marks = new float[2 * trials * MARKS];
        int riskStep = riskStep(design);
        IntStream.range(0, trials).parallel().forEach(i -> {
            Room room = ROOM.get();
            room.fast.clean = clean;
            var pair = new Smoother.Curve[2];
            for (int arm = 0; arm < 2; arm++) {
                pair[arm] = room.smooth(design, numbers, seed, first + i, arm);
                end[2 * i + arm] = (float) pair[arm].end();
                for (int k = 0; k < MARKS; k++) {
                    marks[(2 * i + arm) * MARKS + k] = (float) room.fast.lastAtRisk((k + 1) * riskStep);
                }
                for (int k = 0; k < Smoother.POINTS; k++) {
                    curves[(2 * i + arm) * Smoother.POINTS + k] = (float) pair[arm].hazard()[k];
                }
            }
            Crossing crossing = Crossing.of(pair[0], pair[1], design.step());
            above[2 * i] = (float) crossing.share();
            above[2 * i + 1] = (float) crossing.first();
        });
        return new Batch(first, trials, end, curves, above, marks, Smoother.LEFT);
    }

    /** With the code of the GPU: each thread runs it for one arm after another. */
    static Batch cpuSplines(Design design, int seed, int first, int trials) {
        FloatArray numbers = FloatArray.fromArray(design.numbers());
        var end = new float[2 * trials];
        var curves = new float[2 * trials * Smoother.POINTS];
        var above = new float[2 * trials];
        var marks = new float[2 * trials * MARKS];
        int riskStep = riskStep(design);
        IntStream.range(0, trials).parallel().forEach(i -> {
            SplineRoom room = SPLINE_ROOM.get();
            var pair = new Smoother.Curve[2];
            for (int arm = 0; arm < 2; arm++) {
                int row = 2 * i + arm;
                int people = (arm == 0 ? design.control() : design.treated()).patients();
                for (int k = 0; k < people; k++) {
                    float t = Draw.time(seed, first + i, arm, k, numbers);
                    room.keys[k] = (long) Float.floatToRawIntBits(Math.abs(t)) << 1 | (t > 0 ? 0 : 1);
                }
                java.util.Arrays.sort(room.keys, 0, people);
                for (int k = 0; k < people; k++) {
                    float t = Float.intBitsToFloat((int) (room.keys[k] >> 1));
                    room.times.set(k, (room.keys[k] & 1) == 0 ? t : -t);
                }
                Spline.intervals(room.times, room.events, room.spent, 0, people);
                Spline.fit(room.times, room.events, room.spent, 0, people, room.curve, 0);
                end[row] = Math.abs(room.times.get(people - 1));
                var hazard = new double[Smoother.POINTS];
                for (int k = 0; k < hazard.length; k++) {
                    curves[row * Smoother.POINTS + k] = room.curve.get(k);
                    hazard[k] = room.curve.get(k);
                }
                for (int k = 0; k < MARKS; k++) {
                    int risk = (k + 1) * riskStep;
                    marks[row * MARKS + k] = risk <= people ? Math.abs(room.times.get(people - risk)) : -1;
                }
                pair[arm] = new Smoother.Curve(end[row], hazard, null, null);
            }
            Crossing crossing = Crossing.of(pair[0], pair[1], design.step());
            above[2 * i] = (float) crossing.share();
            above[2 * i + 1] = (float) crossing.first();
        });
        return new Batch(first, trials, end, curves, above, marks, 1);
    }

    private static final class SplineRoom {
        final long[] keys = new long[Design.MOST];
        final FloatArray times = new FloatArray(Design.MOST);
        final FloatArray events = new FloatArray(Design.MOST);
        final FloatArray spent = new FloatArray(Design.MOST);
        final FloatArray curve = new FloatArray(Smoother.POINTS);
    }

    private static final ThreadLocal<SplineRoom> SPLINE_ROOM = ThreadLocal.withInitial(SplineRoom::new);

    private static final ThreadLocal<Room> ROOM = ThreadLocal.withInitial(Room::new);

    private static final class Room {
        final double[] time = new double[Design.MOST];
        final int[] event = new int[Design.MOST];
        final Fast fast = new Fast(Design.MOST);

        Smoother.Curve smooth(Design design, FloatArray numbers, int seed, int trial, int arm) {
            int people = (arm == 0 ? design.control() : design.treated()).patients();
            for (int i = 0; i < people; i++) {
                float t = Draw.time(seed, trial, arm, i, numbers);
                time[i] = Math.abs(t);
                event[i] = t > 0 ? 1 : 0;
            }
            fast.smooth(time, event, people);
            return fast.curve();
        }
    }

    /** All steps as one operator of jitNN, which compiles them and owns the memory of the GPU. */
    private static final CustomOp SIMULATE = CustomOp.builder("simulate").inputs(DType.I32, DType.F32)
            .output((in, n) -> Shape.of(2 * n[0], Kernels.FACTS), DType.F32)
            .output((in, n) -> Shape.of(2 * n[0], Smoother.POINTS), DType.F32)
            .output((in, n) -> Shape.of(n[0], 2), DType.F32)
            .output((in, n) -> Shape.of(2 * n[0], Kernels.MARKS), DType.F32)
            .launch((e, n) -> {
                IntArray run = e.i32(n.in(0));
                FloatArray design = e.f32(n.in(1));
                FloatArray facts = e.f32(n.out(0));
                FloatArray curves = e.f32(n.out(1));
                FloatArray above = e.f32(n.out(2));
                FloatArray marks = e.f32(n.out(3));
                int trials = n.iattr[0];
                int most = n.iattr[1];
                int arms = 2 * trials;
                FloatArray times = e.scratch(arms * most);
                FloatArray other = e.scratch(arms * most);
                FloatArray weight = e.scratch(arms * most);
                IntArray table = e.scratchI32(arms * most);
                FloatArray chosen = e.scratch(arms * Smoother.CHOICES);
                e.task(Emitter.grid1D(arms * most), (graph, id) -> graph.task(id, Kernels::draw, e.context(), run, design, times, most, arms * most));
                e.task(Emitter.grid1D(arms), (graph, id) -> graph.task(id, Kernels::sort, e.context(), times, other, most, arms));
                e.task(Emitter.grid1D(arms), (graph, id) -> graph.task(id, Kernels::prepare, e.context(), run, times, other, weight, table, facts, marks, most, arms));
                if (n.iattr[2] == 1) {
                    e.task(Emitter.grid1D(arms), (graph, id) -> graph.task(id, Spline::kernel, e.context(), run, times, other, weight, facts, curves, most, arms));
                } else {
                    e.task(Emitter.grid1D(arms * Smoother.CHOICES), (graph, id) -> graph.task(id, Kernels::choose, e.context(), run, other, weight, table, facts, chosen, most, arms * Smoother.CHOICES));
                    e.task(Emitter.grid1D(arms * Smoother.POINTS), (graph, id) -> graph.task(id, Kernels::curve, e.context(), other, weight, table, facts, chosen, curves, most, arms * Smoother.POINTS));
                }
                e.task(Emitter.grid1D(trials), (graph, id) -> graph.task(id, Kernels::cross, e.context(), design, facts, curves, above, trials));
            }).build();
}
