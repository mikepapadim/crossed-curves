package demo.crossed;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ai.beestream.jitnn.JitnnRuntime;
import demo.crossed.trial.Design;
import demo.crossed.trial.Fast;
import demo.crossed.trial.Simulation;
import demo.crossed.trial.Summary;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.jboss.logging.Logger;

/** One thread for the GPU; every simulation goes through it. */
@ApplicationScoped
public class Lab {

    private static final Logger LOG = Logger.getLogger("Lab");
    /** Trials at a time: a first answer comes fast, and longer runs keep the GPU busy. */
    private static final int BATCH = 1024;
    private static final int LONG = 4096;

    private final ExecutorService thread = Executors.newSingleThreadExecutor(r -> Thread.ofPlatform().name("lab").daemon().unstarted(r));
    private volatile String device = "";
    private volatile boolean ready;
    private volatile String problem = "";

    void start(@Observes StartupEvent event) {
        thread.submit(() -> {
            try {
                if ("cpu".equalsIgnoreCase(System.getenv("DEVICE"))) {
                    Simulation.useCpu();
                }
                device = Simulation.onGpu() ? JitnnRuntime.onMetal() ? "GPU (Metal)" : "GPU (CUDA)"
                        : "CPU, " + Runtime.getRuntime().availableProcessors() + " threads" + (Fast.VECTORS ? ", Vector API" : "");
                Design design = Design.proportional(300, 300, 1, 40, 0.7, 3, 80, 1000, 0.1);
                Simulation.run(design, 1, 0, BATCH);
                Simulation.run(design, 1, 0, BATCH, true);
                ready = true;
                LOG.infof("simulating on the %s, ready %d ms after the start", device, Start.millis());
            } catch (Throwable e) {
                problem = String.valueOf(e.getMessage());
                LOG.error("The simulation did not start", e);
            }
        });
    }

    void stop(@Observes ShutdownEvent event) {
        thread.shutdown();
    }

    public String device() {
        return device;
    }

    public boolean ready() {
        return ready;
    }

    public String problem() {
        return problem;
    }

    /** @param sample some curves to draw: the first trials */
    public record Outcome(Summary summary, Simulation.Batch sample, double seconds) {
    }

    public Outcome simulate(Design design, int seed, int first, int trials, double interval, double gridEnd, double observed, boolean splines) {
        return on(() -> {
            var summary = new Summary(design, interval, gridEnd);
            Simulation.Batch sample = null;
            long nanos = 0;
            int batches = trials > 2 * BATCH ? LONG : BATCH;
            for (int done = 0; done < trials; done += batches) {
                long start = System.nanoTime();
                Simulation.Batch batch = Simulation.run(design, seed, first + done, Math.min(batches, trials - done), splines);
                nanos += System.nanoTime() - start;
                summary.add(batch, observed);
                sample = sample == null ? batch : sample;
            }
            return new Outcome(summary, sample, nanos / 1e9);
        });
    }

    <T> T on(Callable<T> work) {
        try {
            return thread.submit(work).get();
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException problem ? problem : new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
