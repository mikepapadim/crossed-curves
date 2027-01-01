# On a Mac

GitHub tests every change on macOS, on a virtual M1: the app on Metal and on the CPU, with and without the Leyden cache, and all tests.
See [.github/workflows/build.yml](.github/workflows/build.yml). What no machine there can show is how it does **on a Mac of your own**.
You need Apple silicon, and [JBang](https://www.jbang.dev) or JDK 25 (arm64).

- [ ] **1. It starts.** `jbang crossed@mikepapadim` ends with `simulating on the GPU (Metal)`.
- [ ] **2. It answers.** Open http://localhost:8109. The first page says about 43 % (kernels), and about 26 % after choosing the splines. *Check a trial*, then *Use the example*, says "common".
- [ ] **3. The GPU finishes.** Draw the map on the first page. The terminal shows no line with `The GPU did not finish`. Such a line is not a wrong result, as the work is repeated, but please report it.
- [ ] **4. Speed.** The line below the charts says how long 10,000 trials took.

Please open an issue with the chip, the macOS version, the speed, and the output if something failed. `DEVICE=cpu jbang crossed@mikepapadim` leaves the GPU alone.
