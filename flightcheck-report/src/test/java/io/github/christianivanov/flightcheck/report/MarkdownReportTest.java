package io.github.christianivanov.flightcheck.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MarkdownReportTest {

    @Test
    void rendersEveryKindOfScenarioAndFinding() throws Exception {
        String markdown = MarkdownReport.render(
                Fixtures.mixed(), Fixtures.mixedAttributions(), Fixtures.CONTEXT, Optional.empty());

        assertThat(markdown).startsWith(MarkdownReport.MARKER + "\n## ❌ flightcheck · 2 critical findings");
        GoldenFiles.assertMatches(markdown, "mixed.md");
    }

    @Test
    void cleanComparisonPasses() throws Exception {
        String markdown = MarkdownReport.render(Fixtures.clean(), Map.of(), Fixtures.CONTEXT, Optional.empty());

        assertThat(markdown).contains("## ✅ flightcheck · no regressions");
        GoldenFiles.assertMatches(markdown, "clean.md");
    }

    @Test
    void putsTheLikelyCausesBeforeTheFindings() throws Exception {
        String markdown = MarkdownReport.render(
                Fixtures.mixed(), Fixtures.mixedAttributions(), Fixtures.CONTEXT, Optional.of(Fixtures.explanations()));

        assertThat(markdown.indexOf("Likely causes")).isLessThan(markdown.indexOf("### ❌"));
        GoldenFiles.assertMatches(markdown, "explained.md");
    }

    @Test
    void saysNothingAboutCausesWhenNoneWasAccepted() {
        var nothing = new Explanations("a-model", List.of(), 2);

        String markdown = MarkdownReport.render(Fixtures.clean(), Map.of(), Fixtures.CONTEXT, Optional.of(nothing));

        assertThat(markdown).doesNotContain("Likely causes");
    }
}
