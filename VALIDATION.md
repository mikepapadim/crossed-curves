# Validation against R

Compared with R 4.1.2, `muhaz` 1.2.6.5, `bshazard` 1.2 and `survival`, all with default settings. `./mvnw test` repeats every row, the crossing rates of the kernels with 20,000 trials instead of 60,000; [reference/make.R](reference/make.R) and [reference/classic.R](reference/classic.R) made the numbers of R. Differences 1 to 3 below were measured once, by hand.

| What | R | Here | Accepted |
|---|---|---|---|
| Kernels: bandwidths in 36 data sets of 100, 300 and 1,000 patients | 1,836 | all identical | |
| Kernels: hazards of these data sets | | all within 1 % | 1 % |
| Kernels: do the curves cross? Same 400 trials | 146 cross | the same 146 | |
| Kernels: crossing rate, hazard ratio 0.7, 300 per arm | 40.6 % of 4,000 | 40.5 % of 60,000 | 3 standard errors |
| Kernels: the same, 1,000 per arm | 41.6 % of 4,000 | 42.3 % of 60,000 | 3 standard errors |
| Splines: hazards at all times of the 36 data sets | | largest difference 0.00005 % | 0.1 % |
| Splines: crossing rate, 300 per arm | 31.4 % of 4,000 | 30.2 % of 20,480 | 3.5 standard errors |
| Splines: the same, 1,000 per arm | 25.5 % of 4,000 | 25.2 % of 20,480 | 3.5 standard errors |
| Mean errors by time and patients at risk, constant hazard and mixture | 112 rows | 111 agree | 4.5 standard errors |
| Weibull fit with one hazard ratio, 50 trials (`survreg`) | | equal | |
| Cox ratio with interval, log-rank test, `cox.zph`, restricted means with errors, medians: 60 trials, half with many ties | | largest relative difference 0.0000001 % | 0.0001 % |
| Hazards in steps with one ratio, 12 trials (Poisson regression with `glm`) | | equal | 0.0001 % |
| Level of the three tests without an effect, 20,000 trials | 2.5 % on each side, 5 % | 2.7, 2.6, 2.6 and 4.9 % | 0.5 and 0.7 points |
| Power of the log-rank test, ratio 0.75, 310 events | 71.6 % by the formula of Schoenfeld | 71.3 % | 2 points |
| Kernels on GPU and CPU, 6,144 trials | | same answer in all; in another run of 10,000, 4,325 and 4,324 cross | |


## Metal, on everything added since

A second Apple-silicon run on 2027-01-02, on the code as it stands: `"device":"GPU (Metal)"`, started in 636 ms
plainly and 352 ms with the Leyden cache, 5,808 trials a second with the muhaz smoother at 300 per arm and 7,322
with bshazard. The sweep gave 94 %, 59 % and 28 % crossing with the log-rank test finding 2 %, 67 % and 100 %, the
same figures as CUDA and as the container on plain CPU cores, and the refusals answer in words there too. The
example trial came out at 40.0 % against 40.1 % on CUDA, which is the sampling error of two runs of 10,000 trials.

## The R package, against the running app

Every function of `r/` was called against a live app on 2027-01-01, with the project's own R library:

| Call | What came back |
| --- | --- |
| `cc_plan(patients = 300, hazardRatio = 0.7, trials = 2000)` | 40.2 % cross (38.1 % to 42.4 %); 9.6 %, 6.3 % and 5.5 % while 50, 100 and 200 are at risk |
| `cc_power(...)` | the log-rank test finds the effect 97.1 % of the time |
| `cc_sweep(over = "hazardRatio", values = c(1, 0.8, 0.6), tests = TRUE)` | 94.0 %, 58.6 %, 28.3 % crossing; 2.5 %, 67.4 %, 100 % found |
| `cc_sweep(over = "second", ...)` and `cc_sweep(over = "patients", from = 100, to = 500, steps = 3)` | two settings; 100, 300 and 500 patients |
| `cc_sweep` with neither `values` nor `from` and `to` | stops with "Give values, or from and to." |

The sweep figures are the ones the page, the check script and the container all give, so the R path adds no
difference of its own.

## Known differences

1. **Rounding at time 0.** `muhaz` can end an integral a hair below time 0, by rounding, and then uses the formula of the other edge. For your own data we do the same. Simulated trials end at 0 exactly, so that every device gives the same answer. It changes the crossing rate by 0.1 to 0.3 percentage points.
2. **Rare last digits.** In 9 of 600 trials from a mixture of two Weibulls, one of the 51 bandwidths differed, and the hazard by at most 0.004.
3. **Extreme last points.** In rare trials the bandwidth of `muhaz` shrinks to almost 0 at the end of the curve, and the hazard there becomes 100 or more. We return the same values. The mean error for the last 25 patients at risk in the mixture is therefore not a stable number. It is the one row that is left out.
4. **Splines and very close times.** By default `bshazard` makes an interval between any two times. The shortest one weighs heavily in the overdispersion, so the last digit of a time can change the curve, in R as well as here. GPU and CPU draw times that differ in the last digit now and then: with 1,000 patients, 3 of 512 trials got another answer with CUDA, and 12 of 512 with Metal. The crossing rate hardly moves: 25.2 % and 25.3 % of 20,480 trials.
5. **When the splines stop.** `bshazard` ends its search as soon as lambda is more than 10,000 (`err = 1e-4`), although the curve could still become straighter. We found this by running it, and do the same.
6. **Between the times.** Spline curves are kept at 101 points and read as lines between them, as the kernel curves are.

## What is ours, not the study's

- **How strongly curves cross.** The logarithm of the hazard ratio is read each time some more patients have left, up to 40 times. Its mean above 0 and its mean below 0 are taken, and the smaller one is the strength.
- **The words.** *Common*: at least 20 % of the simulated trials cross as strongly. *Not unusual*: at least 5 %. *Uncommon*: fewer.
- **How well this works.** 200 simulated trials of 400 patients per arm each: with one hazard ratio (0.7), 3 were called uncommon. With hazards that cross a little (Weibull shapes 1 and 1.5), 198 were, and with hazards that cross clearly (0.8 and 2.2), all 200.
- **What it leaves out.** The fitted assumptions are taken as true. Their uncertainty is not simulated; move the sliders to see how much it matters. For times that are far from Weibull, choose hazards in steps.
