package com.acme.matchday;

import java.util.List;
import org.springframework.stereotype.Component;

/** Exports fixtures as CSV, one line each. */
@Component
public class FixtureCsv {

    private static final String HEADER = "home,away,kick-off,odds\n";

    public String export(List<FixtureSummary> fixtures) {
        var csv = new StringBuilder(HEADER);
        for (FixtureSummary fixture : fixtures) {
            appendLine(csv, fixture);
        }
        return csv.toString();
    }

    private static void appendLine(StringBuilder csv, FixtureSummary fixture) {
        csv.append(fixture.homeTeam()).append(',');
        csv.append(fixture.awayTeam()).append(',');
        csv.append(fixture.kickOff()).append(',');
        csv.append(fixture.prices()).append('\n');
    }
}
