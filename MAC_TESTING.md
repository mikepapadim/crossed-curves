# On a Mac

GitHub tests every change on macOS, on a virtual M1: the app on Metal and on the CPU, with and without the Leyden cache, and all tests.
See [.github/workflows/build.yml](.github/workflows/build.yml). What no machine there can show is how it does **on a Mac of your own**.
You need Apple silicon, and [JBang](https://www.jbang.dev) or JDK 25 (arm64).

- [ ] **1. It starts.** `jbang crossed@mikepapadim` ends with `simulating on the GPU (Metal)`.
- [ ] **2. It answers.** Open http://localhost:8109. The first page says about 43 % (kernels), and about 26 % after choosing the splines. *Check a trial*, then *Use the example*, says "common".
- [ ] **3. The GPU finishes.** Draw the map on the first page. The terminal shows no line with `The GPU did not finish`. Such a line is not a wrong result, as the work is repeated, but please report it.
- [ ] **4. Speed.** The line below the charts says how long 10,000 trials took.
- [ ] **5. One assumption at a time.** *How much does one assumption matter?*, over the hazard ratio, must give about
      94 % crossing at 1, 59 % at 0.8 and 28 % at 0.6. Those three are the same on CUDA, on Metal in GitHub's runners
      and on the CPU to the tenth of a percent, so figures far from them mean the backend, not the statistics.

A Mac job on the badge sometimes says **cancelled**, which is not a failure of this code: GitHub gives up waiting
for a scarce Apple runner. Measured over this repository's runs, every cancelled Mac job had waited exactly 15 or 31
minutes for a runner and never started, while the ones that did start, after 18 and 28 minutes, passed. Read a
cancelled Mac job as "not tried", and a red run whose only red job is a cancelled Mac one as green.

Please open an issue with the chip, the macOS version, the speed, and the output if something failed. `DEVICE=cpu jbang crossed@mikepapadim` leaves the GPU alone.
