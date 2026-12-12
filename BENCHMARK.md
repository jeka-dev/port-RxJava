# Gradle vs JeKa: RxJava build benchmark

This fork of [ReactiveX/RxJava](https://github.com/ReactiveX/RxJava) builds with both its original Gradle build
(`build.gradle`, Gradle 9.9.3) and a JeKa build (`jeka.properties`, `jeka.project.deps`, `jeka-src/`). This page
compares their speed on the same sources. What the JeKa build covers, and what it doesn't, is in
[JEKA_PORT.md](JEKA_PORT.md).

The project: 965 main and 1,269 test Java source files, 1,237 test classes, 19,842 tests (JUnit 6 + TestNG),
compiled with JDK 26.

## Results

### Local: Apple M4 Pro (14 cores, 48 GB), macOS 26.6.2

Median of 5 runs (3 for tests), after 1 warmup. Gradle and JeKa runs interleaved.

| Scenario | Gradle | JeKa | |
|---|---:|---:|---|
| Clean compile + package | **3.08 s** | 4.93 s | Gradle 1.6× faster |
| No change (same command again) | **0.43 s** | 1.56 s | Gradle 3.6× faster |
| Compile + all tests, from clean | 3 min 31 s | **2 min 18 s** | JeKa 1.5× faster |

Run-to-run spread was at most 10% (clean/no-change) and 2% (tests). Raw data: [`bench/results-local-m4pro.csv`](bench/results-local-m4pro.csv).

### GitHub Actions: `ubuntu-latest`

GitHub-hosted runner: 4 vCPUs, 15 GB, Ubuntu 26.04. Median of 5 runs (3 for tests), after 1 warmup.

On CI, `build.gradle` forks one test JVM per core (4), while JeKa's `forkCount=auto` stops at half the cores (2). So
two runs: JeKa defaults, and JeKa with as many forks as Gradle (`-D@project.test.forkCount=1C`).

| Scenario | Run 1: Gradle | Run 1: JeKa defaults (2 test forks) | Run 2: Gradle | Run 2: JeKa, 4 test forks |
|---|---:|---:|---:|---:|
| Clean compile + package | **5.84 s** | 10.97 s | **5.67 s** | 9.72 s |
| No change | **0.85 s** | 2.22 s | **0.80 s** | 1.95 s |
| Compile + all tests, from clean | **4 min 54 s** | 7 min 48 s | **5 min 07 s** | 5 min 15 s |

Each run is one job on its own runner, Gradle and JeKa interleaved; compare columns within a run. With the same
number of test forks, JeKa and Gradle run the tests in about the same time on CI (JeKa runs: 305 s, 315 s, 360 s;
Gradle: 300 s, 307 s, 310 s). JeKa's default leaves half the runner's cores unused here.

All test runs green (19,842 tests). Runs: [1](https://github.com/jeka-dev/port-RxJava/actions/runs/48990393258)
([`bench/results-ci-auto.csv`](bench/results-ci-auto.csv)), [2](https://github.com/jeka-dev/port-RxJava/actions/runs/48991757126)
([`bench/results-ci-1C.csv`](bench/results-ci-1C.csv)).

## Scenarios

| Scenario | Gradle | JeKa | Before each run |
|---|---|---|---|
| Clean compile + package | `./gradlew jar` | `jeka project: pack` | `rm -rf build jeka-output` |
| No change | `./gradlew jar` | `jeka project: pack` | nothing (right after the clean run) |
| Compile + all tests | `./gradlew test testNG` | `jeka project: test` | `rm -rf build jeka-output` |

Both produce an equivalent jar: same entries, `module-info.class` at the root, OSGi headers (JeKa through bnd, in
`jeka-src/Custom.java`). The test scenario compiles main and test sources, then runs JUnit and TestNG tests
(Gradle: two tasks, JeKa: one JUnit Platform run with the TestNG engine).

Each tool keeps its caches between runs: the Gradle daemon stays warm, JeKa keeps its compiled `jeka-src` and its
recorded test durations (`.jeka-work/`). Deleting `build/` and `jeka-output/` only removes the build outputs.

## Why the numbers differ

- **Clean build (Gradle faster):** each `jeka` call starts a new JVM, which then compiles in-process; the warm Gradle
  daemon has its JIT-compiled code and javac already loaded.
- **No change (Gradle faster):** JeKa skips compilation (fingerprints), but has no up-to-date check for the jar: it
  recreates it (~0.25 s) and re-runs the bnd step of `jeka-src` (~0.65 s). Gradle skips every task.
- **Tests (JeKa faster):** both run the tests in 7 forked JVMs locally (Gradle: `maxParallelForks` = half the cores
  outside CI; JeKa: `@project.test.forkCount=auto`, up to half the cores). JeKa's forks pull test classes from one
  shared queue, longest first according to the durations recorded on previous runs, so the forks finish together.
  Gradle hands classes to its forks round robin, and runs `test` then `testNG` one after the other.
  Before `forkCount`, JeKa ran everything in one JVM: 13 min 23 s.
  On the 4-vCPU CI runner, that scheduling gains nothing measurable: with 4 forks each, both take about 5 min.
  Probably because with fewer forks, each one runs more classes and an unlucky split matters less.

Test results are the same: 19,842 tests run, 0 failures (1,794–1,795 TCK optional tests aborted with
`SkipException`, which Gradle reports as skipped).

## Setup

- JeKa: master at [`61e3e39`](https://github.com/jeka-dev/jeka/commit/61e3e39891523b661cb8676fbb9a9c90c2d5f9a8),
  built locally. Test `forkCount` is not in a release yet (latest: 0.11.79), so `jeka.version` is commented out in
  `jeka.properties` and the benchmark calls the `jeka` on the `PATH`. JeKa runs on the JDK 26 it downloads
  (`jeka.java.version=26`).
- Gradle: 9.9.3 wrapper, daemon on JDK 25, JDK 26 toolchain.
- Gradle uses its default parallelism; `build.gradle` uses all cores when `CI` is set, half otherwise.

## Reproduce

```shell
bench/benchmark.sh [build-runs] [test-runs]   # defaults: 5 3. Writes bench/results.csv and bench/logs/
JEKA=/path/to/jeka bench/benchmark.sh         # another JeKa launcher
JEKA_TEST_ARGS=-D@project.test.forkCount=4 bench/benchmark.sh   # extra JeKa arguments for the test scenario
```

On GitHub: run the **Benchmark Gradle vs JeKa** workflow (`.github/workflows/benchmark.yml`, manual trigger). It
builds JeKa from source at the given commit, runs the script, prints the medians in the job summary, and uploads
the CSV and logs as the `benchmark-results` artifact. By default it gives JeKa as many test forks as Gradle; clear
the `jeka_test_args` input to keep JeKa's own default.
