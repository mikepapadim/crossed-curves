# Left to test on a Mac

The demo was built and tested on Linux with CUDA. The Metal driver (`tornado-drivers-metal`) and `tornado-mlx` are on the class path, and jitNN should pick
Metal by itself, but **none of this has run on a Mac**. You need Apple silicon, JDK 25 (arm64), and 4 GB of free memory.

```bash
git clone https://github.com/mikepapadim/crossed-curves && cd crossed-curves
unset TORNADOVM_HOME
```

- [ ] **1. Metal is picked.** `./run.sh --plain` ends with `simulating on the GPU (Metal)`. If it says CPU, or reports an error, stop here and report it.
- [ ] **2. It works.** Open http://localhost:8109. The first page says about 43 % (kernels), and about 26 % after choosing the splines. *Check a trial*, then *Use the example*, says "common".
- [ ] **3. The tests pass.** `./mvnw package`: 0 failures.
- [ ] **4. JBang works.** `jbang Demo.java`, then step 2 again.
- [ ] **5. Leyden works.** `./run.sh --rebuild` prints `Recording the AOT cache, once`, then starts. Stop it and run `./run.sh`: it starts without recording.

If something fails, try `DEVICE=cpu ./run.sh --plain`. If it works there, the fault is on the Metal side. Then open an issue with the chip,
the macOS version, and the whole output. When all of it passes, change the Mac note in the README and delete this file.
