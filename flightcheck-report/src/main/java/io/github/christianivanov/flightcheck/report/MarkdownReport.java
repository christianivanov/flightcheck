package io.github.christianivanov.flightcheck.report;

import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.diff.Comparison;
import io.github.christianivanov.flightcheck.diff.Finding;
import io.github.christianivanov.flightcheck.diff.Finding.Kind;
import io.github.christianivanov.flightcheck.diff.ScenarioComparison;
import io.github.christianivanov.flightcheck.diff.Severity;
import java.util.ArrayList;
import java.util.IntSummaryStatistics;
import java.util.List;
import java.util.stream.Collectors;

/** Renders a comparison as the Markdown of a pull request comment. */
public final class MarkdownReport {

    /** Hidden first line, so the GitHub Action can find and update its own comment. */
    public static final String MARKER = "<!-- flightcheck-report -->";

    static final String METHODOLOGY_URL = "https://github.com/christianivanov/flightcheck#how-it-works";

    private MarkdownReport() {
    }

    public static String render(Comparison comparison, ReportContext context) {
        var md = new StringBuilder();
        var verdict = Verdict.of(comparison);
        line(md, MARKER);
        line(md, "## " + verdict.emoji() + " flightcheck · " + headline(comparison, verdict));
        line(md, "");
        line(md, summary(comparison, context));
        var clean = new ArrayList<String>();
        for (var scenario : inReadingOrder(comparison.scenarios())) {
            if (scenario.status() == ScenarioComparison.Status.COMPARED && scenario.findings().isEmpty()
                    && scenario.warnings().isEmpty()) {
                clean.add("`" + scenario.scenario() + "`");
                continue;
            }
            line(md, "");
            scenario(md, scenario, comparison, context);
        }
        if (!clean.isEmpty()) {
            line(md, "");
            line(md, "✅ No significant change in " + String.join(", ", clean) + ".");
        }
        line(md, "");
        line(md, "---");
        line(md, "<sub>" + footer(comparison, context) + "</sub>");
        return md.toString();
    }

    private static String headline(Comparison comparison, Verdict verdict) {
        var regressions = comparison.regressions();
        return switch (verdict) {
            case FAIL -> Format.plural(count(regressions, Severity.CRITICAL), "critical finding");
            case WARN -> Format.plural(count(regressions, Severity.WARNING), "warning");
            case PASS -> "no regressions";
        };
    }

    private static String summary(Comparison comparison, ReportContext context) {
        var regressions = comparison.regressions();
        var parts = new ArrayList<String>();
        long critical = count(regressions, Severity.CRITICAL);
        long warning = count(regressions, Severity.WARNING);
        long info = count(regressions, Severity.INFO);
        if (critical > 0) {
            parts.add("**" + critical + "** critical");
        }
        if (warning > 0) {
            parts.add(bold(warning, "warning"));
        }
        if (info > 0) {
            parts.add("**" + info + "** minor");
        }
        int improvements = comparison.improvements().size();
        if (improvements > 0) {
            parts.add(bold(improvements, "improvement"));
        }
        String findings = parts.isEmpty() ? "no significant changes" : String.join(", ", parts);
        return Format.plural(comparison.scenarios().size(), "scenario") + " compared, `" + context.baseLabel()
                + "` → `" + context.headLabel() + "`: " + findings + ".";
    }

    private static void scenario(StringBuilder md, ScenarioComparison scenario, Comparison comparison, ReportContext context) {
        String name = "`" + scenario.scenario() + "`";
        switch (scenario.status()) {
            case ADDED -> line(md, "### 🆕 " + name + "\nNew in `" + context.headLabel() + "`: nothing to compare it with yet.");
            case REMOVED -> line(md, "### 🗑️ " + name + "\nNot in `" + context.headLabel() + "`: removed or renamed.");
            case INSUFFICIENT_DATA -> line(md, "### ⏳ " + name + "\nNot compared: too few runs.");
            case COMPARED -> compared(md, scenario, comparison, context);
        }
        for (String warning : scenario.warnings()) {
            line(md, "");
            line(md, "> [!WARNING]\n> " + capitalize(warning) + ".");
        }
    }

    private static void compared(StringBuilder md, ScenarioComparison scenario, Comparison comparison, ReportContext context) {
        var regressions = scenario.findings().stream().filter(f -> f.kind() == Kind.REGRESSION).toList();
        var improvements = scenario.findings().stream().filter(f -> f.kind() == Kind.IMPROVEMENT).toList();
        String status = regressions.stream().anyMatch(f -> f.severity() == Severity.CRITICAL) ? "❌"
                : regressions.stream().anyMatch(f -> f.severity() == Severity.WARNING) ? "⚠️" : "✅";
        line(md, "### " + status + " `" + scenario.scenario() + "`");
        if (scenario.findings().isEmpty()) {
            line(md, "No significant change.");
            return;
        }
        if (!regressions.isEmpty()) {
            line(md, "");
            table(md, regressions, comparison, context);
        }
        if (!improvements.isEmpty()) {
            line(md, "");
            line(md, "**Improvements**");
            line(md, "");
            table(md, improvements, comparison, context);
        }
        for (var finding : scenario.findings()) {
            line(md, "");
            details(md, finding, context);
        }
    }

    private static void table(StringBuilder md, List<Finding> findings, Comparison comparison, ReportContext context) {
        line(md, "| | Where | Metric per iteration | " + context.baseLabel() + " → " + context.headLabel()
                + " | Change | Severity | Confidence |");
        line(md, "|---|---|---|---|---|---|---|");
        for (var f : findings) {
            String where = f.frame().isPresent() ? "`" + Format.where(f) + "`" : "_" + Format.where(f) + "_";
            line(md, "| **" + f.id() + "** | " + where + " | " + f.metric().label()
                    + " | " + Format.value(f, f.baseMedian()) + " → " + Format.value(f, f.headMedian())
                    + " | **" + Format.relativeChange(f) + "** | " + severity(f)
                    + " | " + confidence(f, comparison) + " |");
        }
    }

    private static void details(StringBuilder md, Finding f, ReportContext context) {
        line(md, "<details><summary><b>" + f.id() + "</b> · " + f.metric().label() + " in "
                + f.frame().map(frame -> "<code>" + frame.displayName() + "</code>").orElse("the whole scenario")
                + "</summary>");
        line(md, "");
        line(md, "| Side | Median | Runs |");
        line(md, "|---|---|---|");
        line(md, "| " + context.baseLabel() + " | " + Format.value(f, f.baseMedian()) + " | " + Format.values(f, f.baseValues()) + " |");
        line(md, "| " + context.headLabel() + " | " + Format.value(f, f.headMedian()) + " | " + Format.values(f, f.headValues()) + " |");
        line(md, "");
        var notes = new ArrayList<String>();
        notes.add("Mann–Whitney p = " + Format.probability(f.pValue()) + ", Benjamini–Hochberg q = " + Format.probability(f.qValue()) + ".");
        f.frame().ifPresent(frame -> notes.add("Method: `" + frame.className() + "#" + frame.methodName() + "`."));
        f.leaf().filter(leaf -> !f.frame().map(leaf::equals).orElse(false))
                .ifPresent(leaf -> notes.add("Mostly inside `" + leaf.displayName() + "`."));
        if (!f.callers().isEmpty()) {
            notes.add("Called from " + f.callers().stream().sorted().limit(5).map(FrameKey::displayName)
                    .map(name -> "`" + name + "`").collect(Collectors.joining(", ")) + ".");
        }
        line(md, String.join("<br>\n", notes));
        line(md, "");
        line(md, "</details>");
    }

    private static String severity(Finding f) {
        if (f.kind() == Kind.IMPROVEMENT) {
            return "🟢 improvement";
        }
        return switch (f.severity()) {
            case CRITICAL -> "🔴 critical";
            case WARNING -> "🟠 warning";
            case INFO -> "⚪ minor";
        };
    }

    private static String confidence(Finding f, Comparison comparison) {
        return comparison.config().threshold(f.metric()).reliability().name().toLowerCase(java.util.Locale.ROOT);
    }

    private static String footer(Comparison comparison, ReportContext context) {
        IntSummaryStatistics runs = comparison.scenarios().stream()
                .filter(s -> s.status() == ScenarioComparison.Status.COMPARED)
                .flatMapToInt(s -> java.util.stream.IntStream.of(s.baseRuns(), s.headRuns()))
                .summaryStatistics();
        var parts = new ArrayList<String>();
        if (runs.getCount() > 0) {
            parts.add(runs.getMin() == runs.getMax()
                    ? runs.getMin() + " runs per side"
                    : runs.getMin() + "–" + runs.getMax() + " runs per side");
        }
        if (!context.jvm().isBlank()) {
            parts.add(context.jvm());
        }
        parts.add("α = " + comparison.config().alpha());
        parts.add("[how flightcheck decides](" + METHODOLOGY_URL + ")");
        parts.add("flightcheck " + context.toolVersion());
        return String.join(" · ", parts);
    }

    /** {@code **2** warnings} */
    private static String bold(long count, String singular) {
        return "**" + count + "** " + (count == 1 ? singular : singular + "s");
    }

    /** Worst first: critical, warning, then the rest; clean scenarios last; by name within a group. */
    private static List<ScenarioComparison> inReadingOrder(List<ScenarioComparison> scenarios) {
        return scenarios.stream().sorted(java.util.Comparator
                .comparingInt(MarkdownReport::rank)
                .thenComparing(ScenarioComparison::scenario)).toList();
    }

    private static int rank(ScenarioComparison scenario) {
        var worst = scenario.findings().stream().filter(f -> f.kind() == Kind.REGRESSION)
                .map(Finding::severity).max(Enum::compareTo);
        if (worst.isPresent()) {
            return 2 - worst.get().ordinal(); // CRITICAL 0, WARNING 1, INFO 2
        }
        return switch (scenario.status()) {
            case INSUFFICIENT_DATA -> 3;
            case REMOVED -> 4;
            case ADDED -> 5;
            case COMPARED -> scenario.findings().isEmpty() ? 7 : 6;
        };
    }

    private static long count(List<Finding> findings, Severity severity) {
        return findings.stream().filter(f -> f.severity() == severity).count();
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static void line(StringBuilder md, String text) {
        md.append(text).append('\n');
    }
}
