<!-- flightcheck-report -->
## ❌ flightcheck · 2 critical findings

4 scenarios compared, `main` → `PR #42`: **2** critical, **1** warning, **1** improvement.

### 💡 Likely causes
_Written by `a-model` from the findings and the diff, and possibly wrong. The verdict and every number below are computed without it._

**F1, F2** · `FixtureRepository.java:33-39`<br>
The odds are now queried inside the loop, one query per fixture (an N+1).<br>
**Suggested fix:** Load them all in one query, as `withOdds` did.

<sub>1 explanation left out for citing something that is not in the findings or the diff.</sub>

### ❌ `UpcomingFixturesScenario.listUpcoming`

| | Where | Metric per iteration | main → PR #42 | Change | Severity | Confidence | Attribution |
|---|---|---|---|---|---|---|---|
| **F1** | _whole scenario_ | Socket ops | 4 → 42 | **+950 %** | 🔴 critical | high | — |
| **F2** | `FixtureRepository.findUpcoming` | Socket ops | 2 → 40 | **+1900 %** | 🔴 critical | high | changed here |
| **F3** | `OddsMapper.toDto` | Allocated | 20.0 KiB → 24.1 KiB | **+21 %** | 🟠 warning | high | called by changed `FixtureController.upcoming` |

**Improvements**

| | Where | Metric per iteration | main → PR #42 | Change | Severity | Confidence | Attribution |
|---|---|---|---|---|---|---|---|
| **F4** | _whole scenario_ | Exceptions | 2 → 0 | **−100 %** | 🟢 improvement | high | — |

<details><summary><b>F1</b> · Socket ops in the whole scenario</summary>

| Side | Median | Runs |
|---|---|---|
| main | 4 | 4, 4, 4, 4, 4 |
| PR #42 | 42 | 42, 42, 42, 42, 42 |

Mann–Whitney p = 0.0079, Benjamini–Hochberg q = 0.0238.

</details>

<details><summary><b>F2</b> · Socket ops in <code>FixtureRepository.findUpcoming</code></summary>

| Side | Median | Runs |
|---|---|---|
| main | 2 | 2, 2, 2, 2, 2 |
| PR #42 | 40 | 40, 40, 40, 40, 40 |

Mann–Whitney p = 0.0079, Benjamini–Hochberg q = 0.0238.<br>
Method: `com.acme.fixtures.FixtureRepository#findUpcoming` in `src/main/java/com/acme/fixtures/FixtureRepository.java:31-42`.<br>
Mostly inside `NioSocketImpl.write`.<br>
Called from `FixtureController.upcoming`.<br>
This method was changed in `PR #42`.

`src/main/java/com/acme/fixtures/FixtureRepository.java` lines 33–39:

```diff
 List<Fixture> findUpcoming(String league) {
     var fixtures = jdbc.query(UPCOMING, MAPPER, league);
-    return withOdds(fixtures);
+    for (var fixture : fixtures) {
+        fixture.setOdds(jdbc.query(ODDS, ODDS_MAPPER, fixture.id()));
+    }
+    return fixtures;
 }
```

</details>

<details><summary><b>F3</b> · Allocated in <code>OddsMapper.toDto</code></summary>

| Side | Median | Runs |
|---|---|---|
| main | 20.0 KiB | 20.0 KiB, 20.2 KiB, 19.6 KiB, 20.4 KiB, 19.9 KiB |
| PR #42 | 24.1 KiB | 24.0 KiB, 24.2 KiB, 23.9 KiB, 24.5 KiB, 24.1 KiB |

Mann–Whitney p = 0.0079, Benjamini–Hochberg q = 0.0238.<br>
Method: `com.acme.fixtures.OddsMapper#toDto` in `src/main/java/com/acme/fixtures/OddsMapper.java:12-20`.<br>
Mostly inside `StringBuilder.append`.<br>
Called from `FixtureController.upcoming`.<br>
Unchanged, but called by changed code: `FixtureController.upcoming`.

</details>

<details><summary><b>F4</b> · Exceptions in the whole scenario</summary>

| Side | Median | Runs |
|---|---|---|
| main | 2 | 2, 2, 2, 2, 2 |
| PR #42 | 0 | 0, 0, 0, 0, 0 |

Mann–Whitney p = 0.0079, Benjamini–Hochberg q = 0.0238.

</details>

### ⏳ `OddsUpdateScenario.update`
Not compared: too few runs.

> [!WARNING]
> Needs at least 3 runs per side, has 2 base and 5 head.

### 🆕 `SettlementScenario.settle`
New in `PR #42`: nothing to compare it with yet.

✅ No significant change in `FixtureDetailScenario.detail`.

---
<sub>5 runs per side · OpenJDK 64-Bit Server VM (21.0.5+11-LTS) · α = 0.05 · [how flightcheck decides](https://github.com/christianivanov/flightcheck#how-it-works) · flightcheck 0.1.0</sub>
