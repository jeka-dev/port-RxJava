# Jeka port of ReactiveX/RxJava

Upstream: https://github.com/ReactiveX/RxJava (commit 82984a2c057684d7ecdec3c480805ddbb776cb22) — original tool: Gradle 9.9.3 (Groovy DSL)
Status: builds with workarounds

The Gradle build is kept as is: both builds coexist.

## How to build

```shell
jeka project: pack              # compile and package (same scope as ./gradlew jar)
jeka project: test pack         # plus the JUnit 5 and TestNG tests
jeka project: build             # clean, test, pack and Checkstyle (as ./gradlew build, without JaCoCo)
jeka checkstyle: check          # Checkstyle only
```

JeKa downloads JDK 26 itself (`jeka.java.version=26`). No JeKa installation is needed: `./jeka` (or `.\jeka.ps1`)
installs the version set in `jeka.properties`.

## What was ported

| Gradle | JeKa |
|---|---|
| `java-library`, toolchain JDK 26, `-parameters -Xlint:-module -Xlint:unchecked` | `jeka.java.version=26`, `@project.compilation.compilerOptions` (plus `-g`, see gaps) |
| `testImplementation` dependencies | `jeka.project.deps` `[test]` |
| `test` (JUnit Platform) + `testNG` task (TestNG) | one JUnit Platform run with `org.junit.support:testng-engine` |
| `test.maxHeapSize = "1200m"` | `@project.test.jvmOptions=-Xmx1200m` |
| `org.beryx.jar` `moduleConfig` (`src/main/module/module-info.java`) | `jeka-src/Custom.java`: adds `src/main/module` to the main sources |
| `biz.aQute.bnd.builder` (OSGi manifest) | `jeka-src/Custom.java`: post-processes the jar with bndlib |
| `checkstyle` | `dev.jeka:checkstyle-plugin` (picks up `config/checkstyle/checkstyle.xml`) |

Not ported: `jmh` source set and plugin, `com.github.hierynomus.license`, javadoc + `javadoc_cleanup.gradle`, JaCoCo
(the JeKa plugin exists, not wired), signing and Maven Central publishing (`com.vanniktech.maven.publish`).

The produced jar has the same 2025 entries as `./gradlew jar`, `module-info.class` at the root, and the same
uncompressed size (7.34 MB). Its OSGi headers follow the `bundle` task of `build.gradle` (`Export-Package` without
`internal`), which is what the maintainers intended; the `bundle` task itself fails upstream (see Notes).

## Gaps found in Jeka

- **No OSGi / bnd support** — Libraries published for OSGi need `Bundle-*`, `Export-Package` and `Import-Package`
  headers. Workaround: 40 lines in `jeka-src` calling `aQute.bnd.osgi.Analyzer` (bndlib via `@JkDep`) as an extra
  `project.pack.actions` step. bndlib then logs SLF4J "no binder" noise.
- **Classes compiled without local variable tables by default** — JeKa never passes `-g`, so javac uses
  `-g:source,lines`; Maven and Gradle compile with `-g`. Silent difference: the jar was 18% smaller than Gradle's,
  and debuggers show no local variable names for the library. Workaround: add `-g` to `@project.compilation.compilerOptions`.
- **No declarative extra source folder** — `src/main/module` can't be added in `jeka.properties`. Workaround: one
  line in `jeka-src` (`project.compilation.layout.addSources("src/main/module")`).
- **No parallel test forks** — Gradle runs the tests in `maxParallelForks` JVMs (half the cores here); JeKa runs them
  in one forked JVM. Impact: 3.6× longer test run here (see Benchmark). JUnit Jupiter's in-JVM parallel execution
  (documented since jeka-dev/jeka#508) was tried: although upstream marks 168 classes `@Isolated`, 102 tests failed
  (`UndeliverableException`s reaching the global `RxJavaPlugins` error handler of another test, tasks rejected by
  schedulers shut down by another test), and the run hung after 918 of 1,237 classes: a `FlowableBackpressureTests`
  firehose spun for 28 min, its cancellation never coming, and `@Timeout` can't interrupt a busy loop. So the build
  stays sequential: only process isolation fits this suite.
- **`@project.test.jvmOptions` took a single option** — `-Xmx1200m -Dfoo=bar` failed with `Invalid maximum heap size`.
  Fixed in jeka-dev/jeka#507 (after 0.11.79); this port sets one option only.
- **JDK 26 warnings on every run** — with `jeka.java.version=26` JeKa runs on JDK 26 and prints 3
  `WARNING: Final field logStyle ... mutated reflectively` lines (picocli sets a `final` field). Cosmetic for now.
- **`project: scaffold` assumes a new project** — in this existing Gradle project it added `src/main/java/app/Main.java`
  and a test, an `AGENTS.md` claiming there is no `build.gradle`, and FAT jar + main class detection, wrong for a
  library. Workaround: deleted them by hand.
- **Jar always recreated** — `project: pack` has no up-to-date check: the jar is rebuilt even when nothing changed,
  and extra `pack.actions` steps run again. Impact: 1 s of the no-change build here.
- **Default jar name** — `jeka-output/io.reactivex.rxjava4.rxjava.jar` (from the module id) instead of
  `rxjava-4.0.0-SNAPSHOT.jar`. Not a problem, but surprising to Gradle users comparing outputs.

What worked out of the box: JDK 26 download and use, JUnit 6 + TestNG on the same platform run, Checkstyle with the
existing Gradle config (`${config_loc}` included), compiling `module-info.java` with the rest.

## Benchmark

Median of 5 runs after 1 warmup, Gradle daemon warm. Apple M4 Pro (14 cores, 48 GB), macOS 26.6.2, JDK 26.

| Scenario | Gradle | Jeka |
|---|---|---|
| Clean compile + package (`./gradlew jar` / `jeka project: pack`, after a clean) | 3.4 s | 4.9 s |
| No change (same commands again) | 0.50 s | 1.53 s |
| Test compile + all tests, run once (`./gradlew test testNG` / `jeka project: test`) | 3 min 40 s | 13 min 23 s |

- Clean build: Gradle's first runs took 5.2 s, then dropped to 3.2 s as the daemon warmed up; JeKa starts a JVM each time.
- No change: JeKa skips compilation, but always recreates the jar (0.24 s) and, here, re-runs the bnd step of
  `jeka-src` (0.65 s), which has no up-to-date check. Gradle skips both.
- Tests: Gradle runs them in 7 parallel JVMs (`maxParallelForks`), JeKa in one. Both green: JeKa ran 19,842 tests,
  1,794 aborted (TCK optional tests skipped with `SkipException`, which Gradle reports as 1,795 skipped).

## Notes

- Upstream `./gradlew bundle` fails: the `-fixupmessages` instruction contains an unescaped `{`
  (`Illegal repetition near index 40`). `./gradlew jar` works and gets bnd's default manifest (all packages private).
- Upstream's `testNG` task writes its XML reports to `build/test-results/test`, overwriting those of `test`.
- Machine: Apple M4 Pro (14 cores, 48 GB), macOS 26.6.2, Temurin 26.0.2 (JeKa) / OpenJDK 26 (Gradle).
