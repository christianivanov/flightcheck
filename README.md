<div align="center">

# flightcheck

### Your pull request just made the service slower.<br>flightcheck tells you where, by how much, and why, before you merge.

[![CI](https://github.com/christianivanov/flightcheck/actions/workflows/ci.yml/badge.svg)](https://github.com/christianivanov/flightcheck/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
![Java 21+](https://img.shields.io/badge/Java-21%2B-e76f00.svg?logo=openjdk&logoColor=white)
![JDK Flight Recorder](https://img.shields.io/badge/built%20on-JDK%20Flight%20Recorder-555.svg)
![Status](https://img.shields.io/badge/status-early%20development-yellow.svg)

[How it works](#how-it-works) · [Writing a scenario](#writing-a-scenario) · [Measured, not assumed](#measured-not-assumed) · [Roadmap](#roadmap)

</div>

<br>

flightcheck runs your performance scenarios under **JDK Flight Recorder** on `main` and on the
pull request, compares both sides with real statistics, traces each regression to the
**methods the PR changed**, and posts one readable comment on the PR. It can fail the build.

<p align="center">
  <img src="assets/pipeline.svg" width="100%" alt="flightcheck pipeline: 01 Record, JUnit scenarios recorded with JFR, main and PR interleaved N times in fresh JVMs. 02 Measure, metrics per iteration on your own code. 03 Compare, Mann-Whitney U with Benjamini-Hochberg correction and thresholds. 04 Attribute, findings mapped to the methods changed in the git diff. 05 Report, PR comment, JSON and an exit code that gates the merge. An optional LLM step explains findings but never computes them.">
</p>

> [!NOTE]
> **Early development.** Scenarios, recording and measurement work today (see the [roadmap](#roadmap)).
> The PR comment further down shows the output this project is building towards.

## Why

Profilers, JMC, thread dump analyzers and the new wave of profiler MCP servers all help you
diagnose an application that is **already slow**. By then the change that caused it has been
merged, deployed and buried under fifty other commits.

flightcheck moves the question to the one moment it is cheap to answer: **the pull request**.

| | Runs before merge | Compares two builds | Points at the changed code | Explains the cause |
|---|:---:|:---:|:---:|:---:|
| JMC, async-profiler, IDE profilers | | | | |
| Profiler and JFR MCP servers | | | | ✓ |
| JMH | ✓ | by hand | | |
| [JfrUnit](https://github.com/moditect/jfrunit) | ✓ | | | |
| **flightcheck** | **✓** | **✓** | **✓** | **✓** |

### Counts, not stopwatches

Response times on shared CI runners are noise. flightcheck bets on metrics that barely move
between two identical runs, and that a code change moves for real:

| Signal | From JFR | Catches |
|---|---|---|
| **Bytes allocated** per iteration | `jdk.ObjectAllocationSample` | boxing, string building, needless copies |
| **Socket and file operations** per iteration | `jdk.SocketRead/Write`, `jdk.FileRead/Write` | N+1 queries, chatty clients |
| **Exceptions** thrown | `jdk.JavaExceptionThrow` | exceptions as control flow |
| **Lock contention** | `jdk.JavaMonitorEnter/Wait`, `jdk.ThreadPark` | a new `synchronized` on a hot path |
| **Virtual thread pinning** | `jdk.VirtualThreadPinned` | blocking while pinned to a carrier |
| CPU share per method | `jdk.ExecutionSample` | hot loops; low weight, noisy by nature |

## How it works

1. **Record.** Each scenario runs N times per side, every run in a **fresh JVM**, interleaved
   `main → PR → main → PR` on the same runner so machine noise lands on both sides alike.
   Warm-up iterations run before the recording starts.
2. **Measure.** Every metric is divided by the number of iterations, and attributed to the
   first stack frame that belongs to **your** code: `OrderMapper.toDto`, not `Arrays.copyOf`.
3. **Compare.** A change must first be *material*: above the metric's relative threshold and
   absolute floor, so "+300 % of 2 bytes" never pages anyone (counts also have an absolute
   trigger: one more query per request always matters). Material changes then get an exact
   Mann–Whitney U test, ties included, and Benjamini–Hochberg correction. Testing only material
   changes is deliberate: with 5 runs per side the smallest possible p-value is 2/252, so
   correcting over every frame in a large application would make any finding impossible. For the
   same reason flightcheck refuses to compare fewer than 4 runs per side, where no difference
   could ever be significant at α = 0.05.
4. **Attribute.** The git diff and the parsed Java sources say whether the regressing method was
   changed directly, is called more often by a changed caller, or has nothing to do with the PR.
5. **Report.** One PR comment, edited in place on every push, plus JSON and an exit code.
6. **Explain (optional).** An LLM reads the computed findings and the relevant code hunks, never
   the raw recording, and suggests a cause and a fix. Every reference it makes is checked
   against its input, and every number in the report comes from the deterministic engine.

## Writing a scenario

A scenario is a JUnit test. This is the whole thing:

```java
@SpringBootTest(webEnvironment = RANDOM_PORT)
@FlightcheckScenario(warmup = 200, iterations = 2000)
class UpcomingFixturesScenario {

    @Autowired TestRestTemplate http;

    @ScenarioStep
    void listUpcomingFixtures() {
        http.getForObject("/fixtures/upcoming?league=laliga", String.class);
    }
}
```

The step runs `warmup` times unrecorded, then `iterations` times inside a JFR recording, as one
JUnit test: JUnit's own per-test machinery stays out of the measurement. Add `threads = 8` for a
concurrent scenario, or `virtualThreads = true`.

<details>
<summary><b>Maven setup</b>: keep scenarios out of <code>mvn test</code>, run them with <code>-Pflightcheck</code></summary>

```xml
<dependency>
  <groupId>io.github.christianivanov.flightcheck</groupId>
  <artifactId>flightcheck-junit</artifactId>
  <version>0.1.0-SNAPSHOT</version>
  <scope>test</scope>
</dependency>
```

```xml
<plugin>
  <artifactId>maven-surefire-plugin</artifactId>
  <configuration>
    <excludedGroups>flightcheck</excludedGroups>
  </configuration>
</plugin>
```

```xml
<profile>
  <id>flightcheck</id>
  <build>
    <plugins>
      <plugin>
        <artifactId>maven-surefire-plugin</artifactId>
        <configuration>
          <groups>flightcheck</groups>
          <excludedGroups combine.self="override"/>
          <includes>
            <include>**/*Scenario.java</include>
          </includes>
        </configuration>
      </plugin>
    </plugins>
  </build>
</profile>
```

Works with JUnit Jupiter 5.x and 6.x; your project's version is used. Recordings land in
`target/flightcheck/<side>/<Class.step>/run-<n>.jfr`; `flightcheck run` sets the side and run
number, or set them yourself with `FLIGHTCHECK_LABEL=base` and `FLIGHTCHECK_RUN=1`.

</details>

Outside JUnit (a load script, a `main` method), mark the iterations yourself:

```java
try (var it = Flightcheck.iteration("upcoming-fixtures")) {
    client.get("/fixtures/upcoming");
}
```

## What lands in your pull request

*Design target, not yet real output:*

> ### ❌ flightcheck · 1 critical regression
>
> **`UpcomingFixturesScenario.listUpcomingFixtures`**
>
> | | Method | Metric | main → PR | Δ | Confidence | Attribution |
> |---|---|---|---|---|---|---|
> | **F1** | `FixtureRepository.findUpcoming` | Socket ops / iteration | 2 → 21 | **+950 %** | high | changed in this PR |
>
> <details><summary><b>F1</b> · likely cause and suggested fix</summary>
>
> Odds are now loaded lazily for each fixture inside the loop, which turns one query into one
> query per fixture (N+1). Fetch them in the original query with a join fetch.
>
> </details>
>
> <sub>5 runs per side · Temurin 21 · numbers computed by flightcheck, explanation by an LLM</sub>

## Measured, not assumed

flightcheck is only useful if its numbers are right, so every metric is checked against ground
truth on real JDKs. Building the measurement layer already turned up three traps that would
silently corrupt a naive JFR diff:

| Trap | What happens | What flightcheck does |
|---|---|---|
| **Allocation carry-over** | The first allocation sample of each thread is weighted with *everything* the thread allocated before the recording began: warm-up, earlier work, start-up. We measured single samples of 690 MB. | Drops that one sample per thread. |
| **Throttled allocation sampling** | A throttled-away sample loses its weight. Even at 1000/s, more generous than the JDK's own `default.jfc` (150/s) and `profile.jfc` (300/s), totals came out 22–44 % low. | Records unthrottled: the JVM still samples at most once per TLAB. Estimates land within **1 %** of `ThreadMXBean`'s exact count, on JDK 21 and 25. |
| **Stale exception timestamps on JDK 25** | Every `jdk.JavaExceptionThrow` carries the same timestamp from before the recording started, so any time-window filter drops all exceptions. | Detects events stamped before the recording and counts them, saying so in the snapshot. |

CI builds and tests on Temurin 21 and 25.

## Roadmap

- [x] **M0** · Multi-module Maven build, CI on JDK 21 and 25
- [x] **M1** · Iteration marker event, tuned JFR settings, JFR → per-iteration metrics, `flightcheck snapshot`
- [x] **M2** · JUnit extension: `@FlightcheckScenario`, `@ScenarioStep`, warm-up outside the recording
- [x] **M3** · Statistical comparison: exact Mann–Whitney U (ties included), Benjamini–Hochberg, thresholds, severities
- [x] **M4** · Markdown and JSON report, `flightcheck compare`, exit codes
- [x] **M5** · Attribution to changed methods (git diff + JavaParser): direct, via a changed caller, or unrelated
- [ ] **M6** · Optional LLM explanation (LangChain4j: OpenAI, Anthropic, Ollama)
- [ ] **M7** · `flightcheck run` and a GitHub Action with a single, self-updating PR comment
- [ ] **M8** · Demo Spring Boot app with deliberately bad pull requests, and one clean one

**Later:** zero-configuration mode that compares your existing test suite test by test, Maven and
Gradle plugins, JDBC-level query events.

## Try it

Requires JDK 21 or newer; the Maven wrapper is included.

```bash
./mvnw verify                                   # builds flightcheck-cli/target/flightcheck.jar

# Record each side (4+ runs; 5 recommended), then compare:
FLIGHTCHECK_LABEL=base FLIGHTCHECK_RUN=1 ./mvnw test -Pflightcheck   # on main, runs 1..5
FLIGHTCHECK_LABEL=head FLIGHTCHECK_RUN=1 ./mvnw test -Pflightcheck   # on your branch, runs 1..5

git diff main...my-branch > pr.diff
java -jar flightcheck.jar compare \
  --base target/flightcheck/base --head target/flightcheck/head \
  --app-packages com.acme --git-diff pr.diff \
  --base-label main --head-label my-branch

# Inspect one recording:
java -jar flightcheck.jar snapshot target/flightcheck/head/MyScenario.step/run-1.jfr --app-packages com.acme
```

`flightcheck run` (next milestone) will do the checkouts and the interleaved runs for you.

| Exit code | Meaning |
|---|---|
| `0` | No regression at or above `--fail-on` (default `critical`) |
| `1` | A regression at or above `--fail-on` |
| `2` | Invalid usage |
| `3` | A scenario had too few runs to tell anything apart |
| `4` | Unexpected error, such as an unreadable recording; never reported as a regression |

## License

[Apache License 2.0](LICENSE)
