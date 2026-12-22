package io.github.christianivanov.flightcheck.report;

import io.github.christianivanov.flightcheck.attrib.Attribution;
import io.github.christianivanov.flightcheck.attrib.CodeHunk;
import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.diff.Comparison;
import io.github.christianivanov.flightcheck.diff.Finding;
import io.github.christianivanov.flightcheck.diff.ScenarioComparison;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Renders a comparison as JSON for tools. The layout is versioned by
 * {@code schemaVersion}; fields are only ever added within a version.
 */
public final class JsonReport {

    public static final int SCHEMA_VERSION = 1;

    private JsonReport() {}

    /**
     * @param attributions how findings relate to the pull request's changes, by finding id; may be empty
     * @param explanations what an LLM made of the findings; the field is left out if none was asked
     */
    public static String render(
            Comparison comparison,
            Map<String, Attribution> attributions,
            ReportContext context,
            Optional<Explanations> explanations) {
        var root = new LinkedHashMap<String, Object>();
        root.put("schemaVersion", SCHEMA_VERSION);
        var tool = new LinkedHashMap<String, Object>();
        tool.put("name", "flightcheck");
        tool.put("version", context.toolVersion());
        root.put("tool", tool);
        root.put("verdict", Verdict.of(comparison));
        root.put("worstSeverity", comparison.worstSeverity().map(Enum::name).orElse(null));
        var sides = new LinkedHashMap<String, Object>();
        sides.put("base", context.baseLabel());
        sides.put("head", context.headLabel());
        root.put("sides", sides);
        root.put("jvm", context.jvm());
        var config = new LinkedHashMap<String, Object>();
        config.put("alpha", comparison.config().alpha());
        config.put("minRuns", comparison.config().minRuns());
        root.put("config", config);
        root.put(
                "scenarios",
                comparison.scenarios().stream()
                        .map(s -> scenario(s, comparison, attributions))
                        .toList());
        explanations.ifPresent(written -> root.put("explanations", explanations(written)));
        return Json.write(root);
    }

    private static Map<String, Object> explanations(Explanations written) {
        var map = new LinkedHashMap<String, Object>();
        map.put("model", written.model());
        map.put("rejected", written.rejected());
        map.put(
                "accepted",
                written.accepted().stream()
                        .map(explanation -> {
                            var item = new LinkedHashMap<String, Object>();
                            item.put("findings", explanation.findingIds());
                            item.put("cause", explanation.cause());
                            item.put("suggestion", explanation.suggestion());
                            item.put("code", explanation.codeReference().orElse(null));
                            return item;
                        })
                        .toList());
        return map;
    }

    private static Map<String, Object> scenario(
            ScenarioComparison scenario, Comparison comparison, Map<String, Attribution> attributions) {
        var map = new LinkedHashMap<String, Object>();
        map.put("name", scenario.scenario());
        map.put("status", scenario.status());
        map.put("baseRuns", scenario.baseRuns());
        map.put("headRuns", scenario.headRuns());
        map.put("warnings", scenario.warnings());
        map.put(
                "findings",
                scenario.findings().stream()
                        .map(f -> finding(f, comparison, Optional.ofNullable(attributions.get(f.id()))))
                        .toList());
        return map;
    }

    private static Map<String, Object> finding(Finding f, Comparison comparison, Optional<Attribution> attribution) {
        var map = new LinkedHashMap<String, Object>();
        map.put("id", f.id());
        map.put("kind", f.kind());
        map.put("severity", f.severity());
        map.put("metric", f.metric());
        map.put("metricLabel", f.metric().label());
        map.put("unit", f.metric().unit());
        map.put("reliability", comparison.config().threshold(f.metric()).reliability());
        map.put("confidence", Format.confidence(f, comparison, attribution));
        map.put("frame", f.frame().map(JsonReport::frame).orElse(null));
        map.put("leaf", f.leaf().map(JsonReport::frame).orElse(null));
        map.put("callers", f.callers().stream().sorted().map(JsonReport::frame).toList());
        map.put("base", side(f.baseMedian(), f.baseValues()));
        map.put("head", side(f.headMedian(), f.headValues()));
        map.put("absoluteDelta", f.absoluteDelta());
        map.put("relativeDelta", Double.isInfinite(f.relativeDelta()) ? null : f.relativeDelta());
        map.put("pValue", f.pValue());
        map.put("qValue", f.qValue());
        map.put("attribution", attribution.map(JsonReport::attribution).orElse(null));
        return map;
    }

    private static Map<String, Object> attribution(Attribution attribution) {
        var map = new LinkedHashMap<String, Object>();
        map.put("kind", attribution.kind());
        map.put(
                "location",
                attribution
                        .location()
                        .map(l -> {
                            var location = new LinkedHashMap<String, Object>();
                            location.put("file", l.file());
                            location.put("startLine", l.startLine());
                            location.put("endLine", l.endLine());
                            return location;
                        })
                        .orElse(null));
        map.put("changedMethods", attribution.changedMethods());
        map.put("hunks", attribution.hunks().stream().map(JsonReport::hunk).toList());
        return map;
    }

    private static Map<String, Object> hunk(CodeHunk hunk) {
        var map = new LinkedHashMap<String, Object>();
        map.put("reference", hunk.reference());
        map.put("file", hunk.file());
        map.put("startLine", hunk.startLine());
        map.put("endLine", hunk.endLine());
        map.put("diff", hunk.diff());
        return map;
    }

    private static Map<String, Object> side(double median, List<Double> values) {
        var map = new LinkedHashMap<String, Object>();
        map.put("median", median);
        map.put("values", values);
        return map;
    }

    private static Map<String, Object> frame(FrameKey frame) {
        var map = new LinkedHashMap<String, Object>();
        map.put("class", frame.className());
        map.put("method", frame.methodName());
        map.put("descriptor", frame.descriptor());
        map.put("display", frame.displayName());
        return map;
    }
}
