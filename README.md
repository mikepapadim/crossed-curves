# Crossed Curves

The smoothed hazards of your trial cross. Is that real, or does it happen by chance although the treatment effect is the same at all times?

Crossed Curves simulates thousands of trials like yours, smooths the hazards of both arms as the R packages `muhaz` or `bshazard` do, and counts how often they cross. 10,000 trials take a fraction of a second, so the answer moves with the sliders.

![A trial is opened and compared with 10,000 simulated ones; then sliders change the size of a planned trial](media/crossed-curves.gif)

[The same as a film](media/crossed-curves.mp4), at real speed.

It follows [smoothed-hazard-simulation-external](https://github.com/AstraZeneca/smoothed-hazard-simulation-external), the published R code of a study by AstraZeneca. **It is an independent project, not affiliated with or endorsed by AstraZeneca.**

**For research and exploration.** It is not a validated system for regulatory submissions or medical decisions.

## Run it

You need no Java knowledge, and no GPU. With Docker, in a clone of this repository:

```bash
docker build -t crossed-curves -f Containerfile .
docker run --rm -p 127.0.0.1:8109:8109 crossed-curves
```

The image is 364 MB and answers a third of a second after it starts. It simulates on all cores with the Vector API
and gives the same crossing rates as the GPU to the tenth of a percent: 94.0 %, 58.6 % and 28.3 % at hazard ratios
1, 0.8 and 0.6, the same figures the CUDA and Metal runs give.

Or with [JBang](https://www.jbang.dev), without cloning anything; it also uses an NVIDIA GPU if there is one: `jbang crossed@mikepapadim`. Or with JDK 25, in a clone: `./run.sh`.

Then open http://localhost:8109.

**Your data stay on your computer.** The server listens on localhost only, keeps files in memory while it reads them, and the page loads nothing from elsewhere. The rules for your data still apply; use de-identified data.

## What it answers

- **Check a trial.** Open a CSV file with the columns `time`, `event` (1 or 0) and `arm`, or an ADTTE data set as CSV (`AVAL`, `CNSR`, `TRT01P`, `PARAMCD`), with any number of arms and endpoints to choose from. One hazard ratio is fitted to it, with Weibull hazards or with hazards in steps, which assume no shape. Trials with these assumptions are simulated, and you see how many cross at least as strongly as yours. You can change the assumptions.
- **The usual numbers beside it.** Kaplan-Meier curves with the numbers at risk, log cumulative hazards, Cox hazard ratio, log-rank test, test of proportional hazards, and restricted mean time.
- **Plan a trial.** Choose patients, hazard ratio, event times and censoring, and see how often the curves will cross by chance. The ratio can also change once: an effect that starts late, fades or reverses. You see what the log-rank test, the restricted mean time and the test of proportional hazards would find.
- **How far can the curves be trusted?** Most chance crossings come from the end, where few patients are left. With 300 patients per arm and a hazard ratio of 0.7, 41 % of the trials cross to the end of the curves, 18 % while at least 30 patients are at risk, and 11 % while at least 50 are.
- **Errors of the smoother**, by time and by patients at risk, as in the study.
- **How much does one assumption matter?** Change one of patients, hazard ratio, follow-up, censoring, Weibull shape
  or the time the ratio changes, and see the crossing rate with its 95 % interval at each setting, beside what the
  log-rank test would find. 12,000 trials in 1.5 s. Two results worth knowing: with no benefit at all (hazard ratio
  1) the curves cross in 94 % of trials while the log-rank test rightly finds almost nothing; and more patients do
  not make crossing go away, because the smoother follows a finer detail in a bigger trial (60 per arm 61 %, 300 per
  arm 40 %, 2,000 per arm 50 %).
- **Patients against hazard ratio:** a map of 72 designs, with the share of trials that cross, or in which a test finds the benefit.

A result can be saved as a report to print, or as CSV, JSON, SVG or PNG. Settings and seed can be saved too, and give the same trials again.

## Use it from R

```r
remotes::install_github("mikepapadim/crossed-curves", subdir = "r")
library(crossedcurves)
cc_start()                                   # starts the program with JBang, if it does not run yet

mine <- cc_check(read.csv("trial.csv"))      # time, event, arm; or an ADTTE data set
mine                                         # how often chance alone gives a crossing as strong
plot(mine)
cc_plan(patients = 300, hazardRatio = 0.7)   # how often a planned trial would cross
cc_power(patients = 300, earlyRatio = 1, changeAt = 12, hazardRatio = 0.6)  # an effect that starts late
cc_sweep("hazardRatio", values = c(1, 0.9, 0.8, 0.7, 0.6), tests = TRUE)   # how much one assumption matters
```

Without the package, two or three lines of `httr2` do the same: [examples/from-r.R](examples/from-r.R). http://localhost:8109/openapi describes every field.

## Can I believe the numbers?

Compare them: [VALIDATION.md](VALIDATION.md) has our numbers beside those of R, the known differences, and how to repeat it all. In short, on the same data the kernel smoother chooses the same bandwidths as `muhaz` in all 36 test data sets, the splines equal `bshazard` to 6 digits, crossing rates agree within the error of the simulation, and the Cox model and the tests equal those of `survival` to 8 digits.

## How fast?

Trials per second, both arms smoothed and compared, hazard ratio 0.7:

| | R 4.1.2, one core | Java, 32 threads | GPU |
|---|---:|---:|---:|
| Kernels, 300 per arm | 27 | 14,000 | 71,000 |
| Kernels, 1,000 per arm | 9 | 8,600 | 25,000 |
| Splines, 300 per arm | 11 | 37,000 | 30,000 |
| Splines, 1,000 per arm | 4 | 19,000 | 39,000 |

Intel Core i9-14900 and NVIDIA RTX 3070 (PCIe link at Gen 1), after warming up. R can use more cores too; the study runs its trials one after another. For the splines with few patients, the CPU is faster than the GPU.

## How it works

[Quarkus](https://quarkus.io) serves the page and the REST API. The kernels are plain Java methods, which [TornadoVM](https://github.com/beehive-lab/TornadoVM) compiles for the GPU while the program runs, as operators of [jitNN](https://github.com/beestream-ai/jitNN). Without a GPU, all cores do the work, and the Vector API speeds up the kernel smoother. Every patient has their own random numbers, drawn from seed, trial, arm and number, so a trial does not depend on the order. A GPU can stop without an error, so each batch must show that it was finished, or it is repeated. GPU and CPU round differently in the last digit: of 10,000 trials, the number that cross differs by 0 to 2.

`DEVICE=cpu` turns the GPU off, `PORT` changes the port. `./run.sh` records a Leyden AOT cache the first time and starts faster after that. On Macs with Apple silicon it uses the GPU through Metal: every change is tested on a virtual M1 of GitHub, with the same results apart from rounding. Nobody has tried it on a Mac of their own yet; [MAC_TESTING.md](MAC_TESTING.md) says what to look at.

## An experiment that is not in the app

Can a neural network learn to smooth better? [Learn.java](src/test/java/demo/crossed/trial/Learn.java) trains one on four million simulated arms with known hazards. On shapes that it never saw, its curves were usually closer to the truth than both classic smoothers. But it did not cross less by chance than the splines (40 % against 32 % of trials with 300 patients), so it does not help with the question here.

## Licence and credit

Apache 2.0, see [LICENSE](LICENSE) and [NOTICE](NOTICE). The question, the design of the study and the crossing rule come from Jack Williams, Thomas Haugli-Stephens, Michael J. Sweeting, Iain R. Timmins and Robert Hettle at AstraZeneca. `muhaz` and `bshazard` are GPL; their source code was neither read nor used here, only their papers, manuals and results.
