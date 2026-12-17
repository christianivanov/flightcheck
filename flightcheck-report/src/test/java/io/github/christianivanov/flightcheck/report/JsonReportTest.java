package io.github.christianivanov.flightcheck.report;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class JsonReportTest {

    @Test
    void rendersAStableVersionedDocument() throws Exception {
        String json = JsonReport.render(Fixtures.mixed(), Fixtures.mixedAttributions(), Fixtures.CONTEXT);

        assertThat(json).contains("\"schemaVersion\": 1").contains("\"verdict\": \"FAIL\"");
        GoldenFiles.assertMatches(json, "mixed.json");
    }

    @Test
    void escapesStrings() {
        assertThat(Json.write("a \"quoted\"\\path\n\u0001")).isEqualTo("\"a \\\"quoted\\\"\\\\path\\n\\u0001\"\n");
    }

    @Test
    void writesNumbersStably() {
        assertThat(Json.write(java.util.List.of(1.0, 0.1 + 0.2, 2.0 / 252, Double.NaN, 42L)))
                .isEqualTo("[1, 0.3, 0.007936507937, null, 42]\n");
    }
}
