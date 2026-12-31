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
     * @param above share of the times at which the treated arm is at or above the control arm
     */
    public record Batch(int first, int trials, float[] end, float[] curves, float[] above) {
        public boolean crossed(int i) {
            return above[i] > 0;
        }
    }

    private Simulation() {
    }

    public static boolean onGpu() {
        return JitnnRuntime.backend() == Backend.TORNADO;
    }

    public static Batch run(Design design, int seed, int first, int trials) {
        return onGpu() ? gpu(design, seed, first, trials, false) : cpu(design, seed, first, trials, false);
    }

    static Batch gpu(Design design, int seed, int first, int trials, boolean clean) {
        int people = Math.max(design.control().patients(), design.treated().patients());
        int most = Math.max(128, Integer.highestOneBit(people - 1) * 2); // few sizes, so few kernels to compile
        Tensor run = Tensor.of(new int[] {seed, first, design.control().patients(), design.treated().patients(), clean ? 1 : 0}, 5);
        Tensor numbers = Tensor.of(design.numbers(), 2 * Draw.EACH + 2);
        Tensor[] out = SIMULATE.applyAll(new int[] {trials, most}, null, run, numbers);
        float[] facts = out[0].toFloatArray();
        var end = new float[2 * trials];
        for (int i = 0; i < end.length; i++) {
            end[i] = facts[i * Kernels.FACTS];
        }
        return new Batch(first, trials, end, out[1].toFloatArray(), out[2].toFloatArray());
    }

    static Batch cpu(Design design, int seed, int first, int trials, boolean clean) {
        FloatArray numbers = FloatArray.fromArray(design.numbers());
        var end = new float[2 * trials];
        var curves = new float[2 * trials * Smoother.POINTS];
        var above = new float[trials];
        IntStream.range(0, trials).parallel().forEach(i -> {
            Room room = ROOM.get();
            room.fast.clean = clean;
            var pair = new Smoother.Curve[2];
            for (int arm = 0; arm < 2; arm++) {
                pair[arm] = room.smooth(design, numbers, seed, first + i, arm);
                end[2 * i + arm] = (float) pair[arm].end();
                for (int k = 0; k < Smoother.POINTS; k++) {
                    curves[(2 * i + arm) * Smoother.POINTS + k] = (float) pair[arm].hazard()[k];
                }
            }
            above[i] = (float) Crossing.of(pair[0], pair[1], design.step()).share();
        });
        return new Batch(first, trials, end, curves, above);
    }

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
            .output((in, n) -> Shape.of(n[0]), DType.F32)
            .launch((e, n) -> {
                IntArray run = e.i32(n.in(0));
                FloatArray design = e.f32(n.in(1));
                FloatArray facts = e.f32(n.out(0));
                FloatArray curves = e.f32(n.out(1));
                FloatArray above = e.f32(n.out(2));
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
                e.task(Emitter.grid1D(arms), (graph, id) -> graph.task(id, Kernels::prepare, e.context(), run, times, other, weight, table, facts, most, arms));
                e.task(Emitter.grid1D(arms * Smoother.CHOICES), (graph, id) -> graph.task(id, Kernels::choose, e.context(), run, other, weight, table, facts, chosen, most, arms * Smoother.CHOICES));
                e.task(Emitter.grid1D(arms * Smoother.POINTS), (graph, id) -> graph.task(id, Kernels::curve, e.context(), other, weight, table, facts, chosen, curves, most, arms * Smoother.POINTS));
                e.task(Emitter.grid1D(trials), (graph, id) -> graph.task(id, Kernels::cross, e.context(), design, facts, curves, above, trials));
            }).build();
}
