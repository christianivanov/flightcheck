package com.acme.matchday;

import java.util.List;
import org.springframework.stereotype.Component;

/** Exports fixtures as CSV, one line each. */
@Component
public class FixtureCsv {

    private static final String HEADER = "home,away,kick-off,odds\n";

    public String export(List<FixtureSummary> fixtures) {
        String csv = HEADER;
        for (FixtureSummary fixture : fixtures) {
            csv += fixture.homeTeam() + "," + fixture.awayTeam() + ",";
            csv += fixture.kickOff() + "," + fixture.prices() + "\n";
        }
        return csv;
    }
}
