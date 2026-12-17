<div align="center">

# flightcheck

**A bot that tells you, in your pull request, that you just made your service slower:<br>where, by how much, and why.**

[![CI](https://github.com/christianivanov/flightcheck/actions/workflows/ci.yml/badge.svg)](https://github.com/christianivanov/flightcheck/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
![Java](https://img.shields.io/badge/Java-21%2B-orange.svg)
![Status](https://img.shields.io/badge/status-early%20development-yellow.svg)

</div>

flightcheck records your performance scenarios with **JDK Flight Recorder** on `main` and on the
pull request, compares both sides with proper statistics, points at the **changed lines** that
caused each regression, and posts a single, readable comment on the PR. It can fail the build.

> [!NOTE]
> flightcheck is under active development. The scenario API and the PR comment below show the
> design this project is building towards; see the [roadmap](#roadmap) for what works today.

## Why

Most JVM performance tooling (JMC, async-profiler, thread dump analyzers, profiler MCP servers)
helps you diagnose an application that is **already** slow. By then the change that caused it is
merged, deployed, and buried under fifty other commits.

flightcheck works **before the merge**, and asks one question: *does this pull request make things
worse, and where?*

It avoids the usual trap of CI benchmarking. Response times on shared CI runners are noisy, so
flightcheck relies on metrics that barely move between identical runs:

| Signal | JFR source | Why it is trustworthy |
|---|---|---|
| Bytes allocated per iteration | `jdk.ObjectAllocationSample` | Driven by code, not by the machine |
| Socket and file operations per iteration | `jdk.SocketRead/Write`, `jdk.FileRead/Write` | An N+1 query shows up as a count |
| Exceptions thrown | `jdk.JavaExceptionThrow`, `jdk.ExceptionStatistics` | Exact counts |
| Lock contention | `jdk.JavaMonitorEnter/Wait`, `jdk.ThreadPark` | Large shifts survive noise |
| Virtual thread pinning | `jdk.VirtualThreadPinned` | Exact counts |
| CPU share per method | `jdk.ExecutionSample` | Low weight: reported, rarely decisive |

## How it works

```mermaid
flowchart LR
  A["main: N recordings"] --> C["core<br/>JFR to metrics<br/>per iteration"]
  B["PR: N recordings"] --> C
  C --> D["diff<br/>Mann-Whitney U<br/>+ thresholds"]
  G["git diff"] --> E["attrib<br/>findings to<br/>changed methods"]
  D --> E
  E --> F["explain<br/>optional LLM"]
  E --> R["report<br/>PR comment, JSON,<br/>exit code"]
  F --> R
```

1. **Record.** Your scenarios run N times per side, each run in a fresh JVM, interleaved
   `main / PR / main / PR` on the same runner so machine noise hits both sides equally. Warm-up
   happens before recording starts.
2. **Normalize.** Every metric is expressed **per iteration** of the scenario, and attributed to
   the top-most stack frame that belongs to *your* code: `OrderMapper.toDto`, not
   `java.util.Arrays.copyOf`.
3. **Compare.** A non-parametric test (Mann-Whitney U) with multiple-comparison correction, plus
   a minimum relative change and an absolute floor. A finding needs all three, so "+300% of
   2 bytes" never pages anyone.
4. **Attribute.** The git diff and the parsed Java sources tell whether the regressing method was
   changed directly, is called more often by changed code, or is unrelated to the PR.
5. **Explain (optional).** An LLM reads the computed findings and the relevant code hunks, never
   the raw recording, and writes a likely cause and a suggested fix. Every reference it makes is
   checked against the input; every number in the report comes from the deterministic engine.

## Writing a scenario

A scenario is a JUnit 5 test. This is all you write:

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

Scenarios are tagged so they stay out of your regular `mvn test`, and run only when flightcheck
asks for them.

## What lands in the pull request

An illustrative mock-up of the comment flightcheck is designed to post:

> ### ❌ flightcheck: 1 critical regression
>
> **Scenario `UpcomingFixturesScenario`**
>
> | | Method | Metric | main → PR | Δ | Attribution |
> |---|---|---|---|---|---|
> | F1 | `FixtureRepository.findUpcoming` | Socket ops / iteration | 2 → 21 | +950% | direct |
>
> <details><summary>F1: likely cause and suggested fix</summary>
>
> Odds are now loaded lazily for each fixture inside the loop, which turns one query into
> one query per fixture (N+1). Fetch them in the original query with a join fetch.
>
> </details>
>
> <sub>5 runs per side · JDK 21 · methodology</sub>

## Roadmap

- [x] **M0** Multi-module Maven build, CI, license
- [ ] **M1** `flightcheck-api` iteration event, JFR configuration, JFR → metric snapshot, `snapshot` command
- [ ] **M2** JUnit 5 scenario extension (`@FlightcheckScenario`)
- [ ] **M3** Statistical comparison, thresholds and severities
- [ ] **M4** Markdown and JSON report, `compare` command, exit codes
- [ ] **M5** Attribution to changed methods (git diff + JavaParser)
- [ ] **M6** Optional LLM explanation (LangChain4j: OpenAI, Anthropic, Ollama)
- [ ] **M7** `run` command and GitHub Action with a single, updated PR comment
- [ ] **M8** Demo Spring Boot app with deliberately bad (and one clean) pull requests

Later: a zero-configuration mode that compares your existing test suite test by test, Maven and
Gradle plugins, and JDBC-level events.

## Building

Requires JDK 21 or newer. The Maven wrapper is included.

```bash
./mvnw verify
```

## License

[Apache License 2.0](LICENSE)
