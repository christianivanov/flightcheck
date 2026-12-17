package io.github.christianivanov.flightcheck.report;

import java.util.Objects;

/**
 * What a report says about how the comparison was made.
 *
 * @param toolVersion flightcheck version
 * @param baseLabel   name of the base side, for example {@code main}
 * @param headLabel   name of the head side, for example {@code PR #42}
 * @param jvm         JVM the recordings were made on, empty if unknown
 */
public record ReportContext(String toolVersion, String baseLabel, String headLabel, String jvm) {

    public ReportContext {
        Objects.requireNonNull(toolVersion, "toolVersion");
        Objects.requireNonNull(baseLabel, "baseLabel");
        Objects.requireNonNull(headLabel, "headLabel");
        jvm = Objects.requireNonNullElse(jvm, "");
    }
}
