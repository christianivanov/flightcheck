package io.github.christianivanov.flightcheck.report;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MarkdownReportTest {

    @Test
    void rendersEveryKindOfScenarioAndFinding() throws Exception {
        String markdown = MarkdownReport.render(Fixtures.mixed(), Fixtures.mixedAttributions(), Fixtures.CONTEXT);

        assertThat(markdown).startsWith(MarkdownReport.MARKER + "\n## ❌ flightcheck · 2 critical findings");
        GoldenFiles.assertMatches(markdown, "mixed.md");
    }

    @Test
    void cleanComparisonPasses() throws Exception {
        String markdown = MarkdownReport.render(Fixtures.clean(), java.util.Map.of(), Fixtures.CONTEXT);

        assertThat(markdown).contains("## ✅ flightcheck · no regressions");
        GoldenFiles.assertMatches(markdown, "clean.md");
    }
}
