package io.github.christianivanov.flightcheck.report;

import io.github.christianivanov.flightcheck.attrib.Attribution;
import io.github.christianivanov.flightcheck.attrib.CodeHunk;
import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.diff.Comparison;
import io.github.christianivanov.flightcheck.diff.Finding;
import io.github.christianivanov.flightcheck.diff.Finding.Kind;
import io.github.christianivanov.flightcheck.diff.ScenarioComparison;
import io.github.christianivanov.flightcheck.diff.ScenarioComparison.Status;
import io.github.christianivanov.flightcheck.diff.Severity;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Renders a comparison as the Markdown of a pull request comment: a verdict, one section per
 * scenario that needs attention (worst first), and the details of each finding folded away.
 */
public final class MarkdownReport {

    /** Hidden first line, so the GitHub Action can find and update its own comment. */
    public static final String MARKER = "<!-- flightcheck-report -->";

    static final String METHODOLOGY_URL = "https://github.com/christianivanov/flightcheck#how-it-works";

    private final Comparison comparison;
    private final Map<String, Attribution> attributions;
    private final ReportContext context;
    private final Optional<Explanations> explanations;
    private final StringBuilder md = new StringBuilder();

    private MarkdownReport(
            Comparison comparison,
            Map<String, Attribution> attributions,
            ReportContext context,
            Optional<Explanations> explanations) {
        this.comparison = comparison;
        this.attributions = attributions;
        this.context = context;
        this.explanations = explanations;
    }

    /**
     * @param attributions how findings relate to the pull request's changes, by finding id; empty
     *                     when no diff was given, which leaves the attribution column out
     * @param explanations what an LLM made of the findings, if one was asked
     */
    public static String render(
            Comparison comparison,
            Map<String, Attribution> attributions,
            ReportContext context,
            Optional<Explanations> explanations) {
        return new MarkdownReport(comparison, attributions, context, explanations).render();
    }

    private String render() {
        var verdict = Verdict.of(comparison);
        line(MARKER);
        line("## " + verdict.emoji() + " flightcheck · " + headline(verdict));
        line("");
        line(summary());
        explanations.filter(e -> !e.accepted().isEmpty()).ifPresent(this::likelyCauses);

        var clean = new ArrayList<String>();
        for (var scenario : inReadingOrder(comparison.scenarios())) {
            if (needsNoSection(scenario)) {
                clean.add("`" + scenario.scenario() + "`");
            } else {
                line("");
                scenario(scenario);
            }
        }
        if (!clean.isEmpty()) {
            line("");
            line("✅ No significant change in " + String.join(", ", clean) + ".");
        }

        line("");
        line("---");
        line("<sub>" + footer() + "</sub>");
        return md.toString();
    }

    // ------------------------------------------------------------------ top of the comment

    private String headline(Verdict verdict) {
        return switch (verdict) {
            case FAIL -> Format.plural(countRegressions(Severity.CRITICAL), "critical finding");
            case WARN -> Format.plural(countRegressions(Severity.WARNING), "warning");
            case PASS -> "no regressions";
        };
    }

    private String summary() {
        var parts = new ArrayList<String>();
        addCount(parts, countRegressions(Severity.CRITICAL), "critical", "critical");
        addCount(parts, countRegressions(Severity.WARNING), "warning", "warnings");
        addCount(parts, countRegressions(Severity.INFO), "minor", "minor");
        addCount(parts, comparison.improvements().size(), "improvement", "improvements");
        String findings = parts.isEmpty() ? "no significant changes" : String.join(", ", parts);
        return Format.plural(comparison.scenarios().size(), "scenario") + " compared, `" + context.baseLabel() + "` → `"
                + context.headLabel() + "`: " + findings + ".";
    }

    private static void addCount(List<String> parts, long count, String singular, String plural) {
        if (count > 0) {
            parts.add("**" + count + "** " + (count == 1 ? singular : plural));
        }
    }

    // ------------------------------------------------------------------ explanations

    private void likelyCauses(Explanations written) {
        line("");
        line("### 💡 Likely causes");
        line("_Written by `" + written.model() + "` from the findings and the diff, and possibly wrong. "
                + "The verdict and every number below are computed without it._");
        for (var explanation : written.accepted()) {
            line("");
            String code = explanation
                    .codeReference()
                    .map(reference -> " · `" + reference.replaceFirst("^hunk:", "") + "`")
                    .orElse("");
            line("**" + String.join(", ", explanation.findingIds()) + "**" + code + "<br>");
            line(PlainText.of(explanation.cause()) + "<br>");
            line("**Suggested fix:** " + PlainText.of(explanation.suggestion()));
        }
        if (written.rejected() > 0) {
            line("");
            line("<sub>" + Format.plural(written.rejected(), "explanation")
                    + " left out for citing something that is not in the findings or the diff.</sub>");
        }
    }

    // ------------------------------------------------------------------ scenarios

    private void scenario(ScenarioComparison scenario) {
        String name = "`" + scenario.scenario() + "`";
        switch (scenario.status()) {
            case ADDED ->
                line("### 🆕 " + name + "\nNew in `" + context.headLabel() + "`: nothing to compare it with yet.");
            case REMOVED -> line("### 🗑️ " + name + "\nNot in `" + context.headLabel() + "`: removed or renamed.");
            case INSUFFICIENT_DATA -> line("### ⏳ " + name + "\nNot compared: too few runs.");
            case COMPARED -> compared(scenario);
        }
        for (String warning : scenario.warnings()) {
            line("");
            line("> [!WARNING]\n> " + capitalize(warning) + ".");
        }
    }

    private void compared(ScenarioComparison scenario) {
        var regressions = scenario.findings().stream()
                .filter(f -> f.kind() == Kind.REGRESSION)
                .toList();
        var improvements = scenario.findings().stream()
                .filter(f -> f.kind() == Kind.IMPROVEMENT)
                .toList();
        line("### " + statusEmoji(regressions) + " `" + scenario.scenario() + "`");
        if (scenario.findings().isEmpty()) {
            line("No significant change.");
            return;
        }
        if (!regressions.isEmpty()) {
            line("");
            table(regressions);
        }
        if (!improvements.isEmpty()) {
            line("");
            line("**Improvements**");
            line("");
            table(improvements);
        }
        for (var finding : scenario.findings()) {
            line("");
            details(finding);
        }
    }

    private void table(List<Finding> findings) {
        boolean withAttribution = !attributions.isEmpty();
        line("| | Where | Metric per iteration | " + context.baseLabel() + " → " + context.headLabel()
                + " | Change | Severity | Confidence |" + (withAttribution ? " Attribution |" : ""));
        line("|---|---|---|---|---|---|---|" + (withAttribution ? "---|" : ""));
        for (var f : findings) {
            String where = f.frame().isPresent() ? "`" + Format.where(f) + "`" : "_" + Format.where(f) + "_";
            String row = "| **" + f.id() + "** | " + where + " | " + f.metric().label()
                    + " | " + Format.value(f, f.baseMedian()) + " → " + Format.value(f, f.headMedian())
                    + " | **" + Format.relativeChange(f) + "** | " + severity(f)
                    + " | " + confidence(f) + " |";
            if (withAttribution) {
                row += " " + attribution(f).map(Format::attribution).orElse("—") + " |";
            }
            line(row);
        }
    }

    // ------------------------------------------------------------------ one finding, folded

    private void details(Finding f) {
        String subject = f.frame()
                .map(frame -> "<code>" + frame.displayName() + "</code>")
                .orElse("the whole scenario");
        line("<details><summary><b>" + f.id() + "</b> · " + f.metric().label() + " in " + subject + "</summary>");
        line("");
        line("| Side | Median | Runs |");
        line("|---|---|---|");
        line("| " + context.baseLabel() + " | " + Format.value(f, f.baseMedian()) + " | "
                + Format.values(f, f.baseValues()) + " |");
        line("| " + context.headLabel() + " | " + Format.value(f, f.headMedian()) + " | "
                + Format.values(f, f.headValues()) + " |");
        line("");
        line(String.join("<br>\n", notes(f)));
        for (CodeHunk hunk : attribution(f).map(Attribution::hunks).orElse(List.of())) {
            line("");
            line("`" + hunk.file() + "` lines " + hunk.startLine() + "–" + hunk.endLine() + ":");
            line("");
            line("```diff");
            line(hunk.diff());
            line("```");
        }
        line("");
        line("</details>");
    }

    private List<String> notes(Finding f) {
        var notes = new ArrayList<String>();
        notes.add("Mann–Whitney p = " + Format.probability(f.pValue()) + ", Benjamini–Hochberg q = "
                + Format.probability(f.qValue()) + ".");
        f.frame().ifPresent(frame -> notes.add("Method: " + declaration(f, frame) + "."));
        f.leaf()
                .filter(leaf -> !f.frame().map(leaf::equals).orElse(false))
                .ifPresent(leaf -> notes.add("Mostly inside `" + leaf.displayName() + "`."));
        if (!f.callers().isEmpty()) {
            var firstCallers = f.callers().stream().sorted().limit(5).map(FrameKey::displayName);
            notes.add("Called from " + asCode(firstCallers) + ".");
        }
        attribution(f).ifPresent(attribution -> notes.add(attributionNote(attribution)));
        return notes;
    }

    private String attributionNote(Attribution attribution) {
        return switch (attribution.kind()) {
            case DIRECT -> "This method was changed in `" + context.headLabel() + "`.";
            case CALLEE ->
                "Unchanged, but called by changed code: " + asCode(attribution.changedMethods().stream()) + ".";
            case UNATTRIBUTED -> "Nothing on its stacks was changed: possibly an indirect effect, or noise.";
        };
    }

    /** {@code `A.b`, `C.d`}: names as inline code, comma-separated. */
    private static String asCode(Stream<String> names) {
        return names.map(name -> "`" + name + "`").collect(Collectors.joining(", "));
    }

    /** {@code `com.acme.OrderMapper#toDto` in `src/.../OrderMapper.java:4-9`}, the file when known. */
    private String declaration(Finding f, FrameKey frame) {
        String method = "`" + frame.className() + "#" + frame.methodName() + "`";
        String file = attribution(f)
                .flatMap(Attribution::location)
                .map(l -> " in `" + l.file() + ":" + l.startLine() + "-" + l.endLine() + "`")
                .orElse("");
        return method + file;
    }

    // ------------------------------------------------------------------ small pieces

    private Optional<Attribution> attribution(Finding f) {
        return Optional.ofNullable(attributions.get(f.id()));
    }

    private String confidence(Finding f) {
        return Format.confidence(f, comparison, attribution(f)).name().toLowerCase(Locale.ROOT);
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

    private static String statusEmoji(List<Finding> regressions) {
        if (regressions.stream().anyMatch(f -> f.severity() == Severity.CRITICAL)) {
            return "❌";
        }
        return regressions.stream().anyMatch(f -> f.severity() == Severity.WARNING) ? "⚠️" : "✅";
    }

    private String footer() {
        var parts = new ArrayList<String>();
        runsPerSide().ifPresent(parts::add);
        if (!context.jvm().isBlank()) {
            parts.add(context.jvm());
        }
        parts.add("α = " + comparison.config().alpha());
        parts.add("[how flightcheck decides](" + METHODOLOGY_URL + ")");
        parts.add("flightcheck " + context.toolVersion());
        return String.join(" · ", parts);
    }

    private Optional<String> runsPerSide() {
        var runs = comparison.scenarios().stream()
                .filter(s -> s.status() == Status.COMPARED)
                .flatMapToInt(s -> IntStream.of(s.baseRuns(), s.headRuns()))
                .summaryStatistics();
        if (runs.getCount() == 0) {
            return Optional.empty();
        }
        return Optional.of(
                runs.getMin() == runs.getMax()
                        ? runs.getMin() + " runs per side"
                        : runs.getMin() + "–" + runs.getMax() + " runs per side");
    }

    private long countRegressions(Severity severity) {
        return comparison.regressions().stream()
                .filter(f -> f.severity() == severity)
                .count();
    }

    /** A compared scenario with nothing to say folds into the closing "no significant change" line. */
    private static boolean needsNoSection(ScenarioComparison scenario) {
        return scenario.status() == Status.COMPARED
                && scenario.findings().isEmpty()
                && scenario.warnings().isEmpty();
    }

    /** Worst first: critical, warning, minor; then insufficient, removed, added; clean last. */
    private static List<ScenarioComparison> inReadingOrder(List<ScenarioComparison> scenarios) {
        return scenarios.stream()
                .sorted(Comparator.comparingInt(MarkdownReport::readingRank)
                        .thenComparing(ScenarioComparison::scenario))
                .toList();
    }

    private static int readingRank(ScenarioComparison scenario) {
        var worst = scenario.findings().stream()
                .filter(f -> f.kind() == Kind.REGRESSION)
                .map(Finding::severity)
                .max(Comparator.naturalOrder());
        if (worst.isPresent()) {
            return switch (worst.get()) {
                case CRITICAL -> 0;
                case WARNING -> 1;
                case INFO -> 2;
            };
        }
        return switch (scenario.status()) {
            case INSUFFICIENT_DATA -> 3;
            case REMOVED -> 4;
            case ADDED -> 5;
            case COMPARED -> scenario.findings().isEmpty() ? 7 : 6;
        };
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private void line(String text) {
        md.append(text).append('\n');
    }
}
