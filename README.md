<div align="center">

# flightcheck

### Your pull request just made the service slower.<br>flightcheck tells you where, by how much, and why, before you merge.

[![CI](https://github.com/christianivanov/flightcheck/actions/workflows/ci.yml/badge.svg)](https://github.com/christianivanov/flightcheck/actions/workflows/ci.yml)
[![Coverage](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fchristianivanov%2Fflightcheck%2Fbadges%2Fcoverage.json)](https://github.com/christianivanov/flightcheck/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
![Java 21+](https://img.shields.io/badge/Java-21%2B-e76f00.svg?logo=openjdk&logoColor=white)
![JDK Flight Recorder](https://img.shields.io/badge/built%20on-JDK%20Flight%20Recorder-555.svg)
![Status](https://img.shields.io/badge/status-early%20development-yellow.svg)

[How it works](#how-it-works) · [GitHub Action](#in-github-actions) · [Writing a scenario](#writing-a-scenario) · [Measured, not assumed](#measured-not-assumed) · [Roadmap](#roadmap)

</div>

<br>

flightcheck runs your performance scenarios under **JDK Flight Recorder** on `main` and on the
pull request, compares both sides with real statistics, traces each regression to the
**methods the PR changed**, and posts one readable comment on the PR. It can fail the build.

<p align="center">
  <img src="assets/pipeline.svg" width="100%" alt="flightcheck pipeline: 01 Record, your JUnit tests recorded with JFR, main and PR interleaved N times in fresh JVMs. 02 Measure, metrics per iteration on your own code. 03 Compare, Mann-Whitney U with Benjamini-Hochberg correction and thresholds. 04 Attribute, findings mapped to the methods changed in the git diff. 05 Report, PR comment, JSON and an exit code that gates the merge. An optional LLM step explains findings but never computes them.">
</p>

> [!NOTE]
> **Early development.** Recording your existing tests, comparison, attribution, the report,
> `flightcheck run`, the GitHub Action, the [demo](#see-it-work) and the optional LLM explanation
> work today. It is not on Maven Central yet (see the [roadmap](#roadmap)).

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

1. **Record.** Your test suite runs N times per side, every run in a **fresh JVM**, interleaved
   `main → PR → main → PR` on the same runner so machine noise lands on both sides alike. Every
   test is compared on its own; dedicated scenarios add warm-up and thousands of iterations.
2. **Measure.** Every metric is divided by the number of executions, and attributed to the
   first stack frame that belongs to **your** code: `OrderMapper.toDto`, not `Arrays.copyOf`.
3. **Compare.** A change must first be *material*: above the metric's relative threshold and
   absolute floor, so "+300 % of 2 bytes" never pages anyone (counts also have an absolute
   trigger: one more query per request always matters). Work that only moved from one method to
   another, as when extracting a method, is not a change. Material changes then get an exact
   Mann–Whitney U test, ties included, and Benjamini–Hochberg correction. Testing only material
   changes is deliberate: with 5 runs per side the smallest possible p-value is 2/252, so
   correcting over every frame in a large application would make any finding impossible. For the
   same reason flightcheck refuses to compare fewer than 4 runs per side, where no difference
   could ever be significant at α = 0.05.
4. **Attribute.** The git diff and the parsed Java sources say whether the regressing method was
   changed directly, is called more often by a changed caller, or has nothing to do with the PR.
5. **Report.** One PR comment, edited in place on every push, plus JSON and an exit code.
6. **Explain (optional).** An LLM reads the computed findings and the pull request's diff, never
   the raw recording, and [suggests a cause and a fix](#likely-causes-from-an-llm). It cannot change
   a number or the verdict.

## Your tests, unchanged

Nobody writes new tests to try a tool. flightcheck records the ones you already have: add one
test dependency and nothing else, no annotation, no base class, no code.

```xml
<dependency>
  <groupId>io.github.christianivanov.flightcheck</groupId>
  <artifactId>flightcheck-junit</artifactId>
  <version>0.1.0-SNAPSHOT</version>
  <scope>test</scope>
</dependency>
```

JUnit loads flightcheck's listener by itself. It stays idle in a normal `mvn test`; when a side is
given (`FLIGHTCHECK_LABEL=base`, as `flightcheck run` does), the whole test run is recorded
once, with a marker around each test, and every test becomes a scenario of its own:

> ### ❌ `CheckoutServiceTest.validatesCouponCodes`
>
> | | Where | Metric per iteration | main → PR | Change | Severity | Confidence |
> |---|---|---|---|---|---|---|
> | **F1** | _whole scenario_ | Exceptions | 0 → 600 | **new** | 🔴 critical | high |
> | **F2** | `CouponValidator.validate` | Exceptions | 0 → 600 | **new** | 🔴 critical | high |

What makes that work on tests that run once rather than thousands of times:

- **Counts are exact per test.** A query, a file write or an exception is the same number on
  every run, however busy the runner. Allocation per test comes from the JVM's exact per-thread
  counter, not from samples, which only arrive about once per TLAB.
- **Work between tests is left out:** class set-up, a Spring context starting, JUnit itself.
- **Class loading is not file I/O.** The JVM reads each class from its jar once, in whichever test
  needs it first. Those reads are left out of the file metrics: in a three-test sample suite they
  were 1,284 of 1,310 file operations. The memory it takes does count, in the first test to use a
  class, so a PR that changes which test comes first can move that allocation from one to the other.
- **Garbage collections are left out.** One lands in whichever test fills up the heap, mostly with
  what earlier tests allocated. Scenarios do count them.
- **Parallel tests** are told apart by thread.
- **On JDK 25 and 26 exceptions cannot be placed in a test** (see [Measured, not
  assumed](#measured-not-assumed)). They are compared across the whole run instead, method by
  method, under `all tests`.

Time and CPU are recorded too, but a single execution of a test is no benchmark: for a hot path
that deserves a real measurement, write a scenario.

## In GitHub Actions

One workflow, next to your usual CI:

```yaml
name: flightcheck
on: pull_request

permissions:
  contents: read
  pull-requests: write    # to comment on the pull request

concurrency:
  group: flightcheck-${{ github.event.pull_request.number }}
  cancel-in-progress: true

jobs:
  flightcheck:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v7
        with:
          fetch-depth: 0      # both sides of the comparison need the history
      - uses: actions/setup-java@v6
        with:
          distribution: temurin
          java-version: '21'
          cache: maven
      - uses: christianivanov/flightcheck@main
        with:
          app-packages: com.acme
```

The action checks out the pull request's base and head side by side, runs your tests on each in
turn, every run in fresh JVMs, and posts the report as **one comment that it edits on every
push**. The whole report is also in the job summary, and the job fails on a regression at or
above `fail-on`.

| Input | Default | |
|---|---|---|
| `app-packages` | any class outside the JDK | Your packages, so that findings point at your code, not at libraries |
| `runs` | `6` | Runs per side; at least 4 |
| `command` | `./mvnw -B -ntp test` | What runs your tests; `mvn` when there is no wrapper |
| `project-dir` | `.` | Where to run it, for a project in a subdirectory |
| `fail-on` | `critical` | `none`, `info`, `warning` or `critical` |
| `comment` | `true` | Post the PR comment |
| `explain` | none | `anthropic` or `openai`: [likely causes, from an LLM](#likely-causes-from-an-llm) |
| `explain-model` | see there | The model to ask |
| `explain-api-key` | none | The provider's API key, from a secret |

Pull requests from forks get a read-only token: there the report stays in the job summary. Until
flightcheck is on Maven Central, the action builds it from source first, which also makes
`flightcheck-junit` available to your build.

## Likely causes, from an LLM

Off by default. With `--explain`, an LLM gets the regressions and the pull request's diff, and the
report starts with what probably caused them and how to fix it:

```bash
export ANTHROPIC_API_KEY=...
java -jar flightcheck.jar run --base main --app-packages com.acme --explain anthropic
```

| `--explain` | Key | `--explain-model` |
|---|---|---|
| `anthropic` | `ANTHROPIC_API_KEY` | `claude-opus-5-6` unless you choose another |
| `openai` | `OPENAI_API_KEY` | required |
| `ollama` | none: it runs on your machine, or at `OLLAMA_BASE_URL` | required |

In the action, set `explain: anthropic` and `explain-api-key: ${{ secrets.ANTHROPIC_API_KEY }}`.

What keeps it honest:

- **It explains, it does not measure.** The findings are computed before it is asked, in one
  request, and only when there is a regression. If it fails, you get the same report without
  explanations, and the same exit code.
- **Its references are checked.** An explanation that cites a finding, a piece of the diff, a
  method or a figure it was not given is left out, and the report says how many were.
- **Its text is only text.** Whoever writes the pull request writes part of the prompt, so the
  answer cannot mention people or add links, images or HTML to the comment.
- **Your code leaves only if you ask.** `anthropic` and `openai` receive the diff;
  with `ollama` nothing leaves your machine.

## Writing a scenario

A scenario is a JUnit test that runs one step many times. This is the whole thing:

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

Works with JUnit Jupiter 5.8 or newer and 6.x (CI checks 5.8, 5.14 and 6); your project's
version is used. Recordings land in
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

Real output, from [a pull request](https://github.com/christianivanov/flightcheck/pull/1) on the [demo application](demo) that "simplifies" a query
and turns it into an N+1. Six of its twelve findings, all in one test:

> ## ❌ flightcheck · 9 critical findings
>
> ### ❌ `FixtureServiceTest.listsUpcomingFixturesWithTheirOdds`
>
> | | Where | Metric per iteration | main → PR #1 | Change | Severity | Attribution |
> |---|---|---|---|---|---|---|
> | **F2** | _whole scenario_ | Allocated | 15.2 MiB → 38.2 MiB | **+151 %** | 🔴 critical | — |
> | **F4** | `FixtureService.upcoming` | Allocated | 7.0 MiB → 22.8 MiB | **+228 %** | 🔴 critical | changed here |
> | **F5** | _whole scenario_ | Socket ops | 36 → 204 | **+467 %** | 🔴 critical | — |
> | **F6** | `FixtureSummary.of` | Socket ops | 0 → 80 | **new** | 🔴 critical | called by changed `FixtureService.upcoming` |
> | **F7** | _whole scenario_ | Socket bytes | 20.4 KiB → 38.1 KiB | **+87 %** | 🔴 critical | — |
> | **F8** | `FixtureSummary.of` | Socket bytes | 0 B → 15.6 KiB | **new** | 🔴 critical | called by changed `FixtureService.upcoming` |
>
> <details><summary><b>F6</b> · Socket ops in <code>FixtureSummary.of</code></summary>
>
> | Side | Median | Runs |
> |---|---|---|
> | main | 0 | 0, 0, 0, 0, 0, 0 |
> | PR #1 | 80 | 80, 80, 80, 80, 80, 80 |
>
> Mann–Whitney p = 0.0022, Benjamini–Hochberg q = 0.0028.<br>
> Unchanged, but called by changed code: `FixtureService.upcoming`.
>
> ```diff
>      @Transactional(readOnly = true)
>      public List<FixtureSummary> upcoming(String league) {
> -        return fixtures.findUpcoming(league).stream().map(FixtureSummary::of).toList();
> +        return fixtures.findByLeagueOrderByKickOff(league).stream().map(FixtureSummary::of).toList();
>      }
> ```
>
> </details>

### See it work

[`demo`](demo) is a small Spring Boot application with ordinary tests: no flightcheck annotation,
only the test dependency. Four open pull requests, all passing those tests:

| Pull request | What it really does | flightcheck |
|---|---|---|
| [Simplify the upcoming fixtures query](https://github.com/christianivanov/flightcheck/pull/1) | Drops a `join fetch`: one query becomes 21 | ❌ Socket ops 36 → 204 |
| [Accept any valid number as a stake](https://github.com/christianivanov/flightcheck/pull/2) | Rejects bad input with an exception | ❌ Exceptions 0 → 1 when the text is not a number |
| [Build the CSV with plain strings](https://github.com/christianivanov/flightcheck/pull/3) | `+=` in a loop | ❌ Allocated 6.6 MiB → 12.3 MiB |
| [Extract the CSV line into its own method](https://github.com/christianivanov/flightcheck/pull/4) | A clean refactoring | ✅ No significant changes |

## Measured, not assumed

flightcheck is only useful if its numbers are right, so every metric is checked against ground
truth on real JDKs. Building the measurement layer has turned up four traps that would silently
corrupt a naive JFR diff:

| Trap | What happens | What flightcheck does |
|---|---|---|
| **Allocation carry-over** | The first allocation sample of each thread is weighted with *everything* the thread allocated before the recording began: warm-up, earlier work, start-up. We measured single samples of 690 MB. | Drops that one sample per thread. |
| **Throttled allocation sampling** | A throttled-away sample loses its weight. Even at 1000/s, more generous than the JDK's own `default.jfc` (150/s) and `profile.jfc` (300/s), totals came out 22–44 % low. | Records unthrottled: the JVM still samples at most once per TLAB. Estimates land within **1 %** of `ThreadMXBean`'s exact count, on JDK 21 and 25. |
| **Stale exception timestamps on JDK 25 and 26** | Every `jdk.JavaExceptionThrow` carries the same timestamp from before the recording started, so any time-window filter drops all exceptions, and no exception can be placed in a test. Setting the event's new `throttle` does not help; neither does the end time. | Detects events stamped before the recording. A scenario counts them, saying so in the snapshot; a test suite compares them across the whole run, method by method. |
| **Stale allocation samples** | The first recording in a JVM can hold allocation samples stamped before it started, weighted with allocation from before it. | Drops them, like the carry-over sample. |

CI builds and tests on Temurin 21 and 25.

## Roadmap

- [x] **M0** · Multi-module Maven build, CI on JDK 21 and 25
- [x] **M1** · Iteration marker event, tuned JFR settings, JFR → per-iteration metrics, `flightcheck snapshot`
- [x] **M2** · JUnit extension: `@FlightcheckScenario`, `@ScenarioStep`, warm-up outside the recording
- [x] **M3** · Statistical comparison: exact Mann–Whitney U (ties included), Benjamini–Hochberg, thresholds, severities
- [x] **M4** · Markdown and JSON report, `flightcheck compare`, exit codes
- [x] **M5** · Attribution to changed methods (git diff + JavaParser): direct, via a changed caller, or unrelated
- [x] **Existing tests** · Zero-change recording of a whole test suite, compared test by test
- [x] **M7** · `flightcheck run` and a GitHub Action with a single, self-updating PR comment
- [x] **M6** · Optional LLM explanation (LangChain4j: OpenAI, Anthropic, Ollama), with every reference checked
- [x] **M8** · Demo Spring Boot app with deliberately bad pull requests, and one clean one

**Next:** Maven Central.

**Later:** fewer runs for counts that never vary, Maven and Gradle plugins, JDBC-level query events.

## Try it

Requires JDK 21 or newer; the Maven wrapper is included. `./mvnw verify` also checks the
formatting (fix it with `./mvnw spotless:apply`) and writes coverage reports to each module's
`target/site/jacoco`.

```bash
./mvnw install -DskipTests      # flightcheck-cli/target/flightcheck.jar, and flightcheck-junit for your build

# In your project, with flightcheck-junit as a test dependency, on your branch:
java -jar flightcheck.jar run --base main --app-packages com.acme
```

`run` checks out `main` (where your branch started from) and your branch's last commit in
temporary git worktrees, leaving your checkout alone, then runs `./mvnw test` on each, six times
in turn. Recordings, test logs, the diff and the reports land in `target/flightcheck`. Pass
`--command` for any other way of running your tests.

<details>
<summary><b>Step by step</b>: record each side yourself, then <code>compare</code></summary>

```bash
FLIGHTCHECK_LABEL=base FLIGHTCHECK_RUN=1 ./mvnw test   # on main, runs 1..6
FLIGHTCHECK_LABEL=head FLIGHTCHECK_RUN=1 ./mvnw test   # on your branch, runs 1..6

git diff main...my-branch > pr.diff
java -jar flightcheck.jar compare \
  --base target/flightcheck/base --head target/flightcheck/head \
  --app-packages com.acme --git-diff pr.diff \
  --base-label main --head-label my-branch

# Inspect one recording:
java -jar flightcheck.jar snapshot target/flightcheck/head/MyScenario.step/run-1.jfr --app-packages com.acme
```

</details>

| Exit code | Meaning |
|---|---|
| `0` | No regression at or above `--fail-on` (default `critical`) |
| `1` | A regression at or above `--fail-on` |
| `2` | Invalid usage |
| `3` | A scenario had too few runs to tell anything apart |
| `4` | Unexpected error, such as an unreadable recording or failing tests; never reported as a regression |

## License

[Apache License 2.0](LICENSE)
