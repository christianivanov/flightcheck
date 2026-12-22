package com.acme.matchday;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FixtureController {

    private final FixtureService fixtures;
    private final FixtureCsv csv;

    FixtureController(FixtureService fixtures, FixtureCsv csv) {
        this.fixtures = fixtures;
        this.csv = csv;
    }

    @GetMapping("/fixtures/upcoming")
    List<FixtureSummary> upcoming(@RequestParam String league) {
        return fixtures.upcoming(league);
    }

    @GetMapping(path = "/fixtures/upcoming.csv", produces = "text/csv")
    String upcomingAsCsv(@RequestParam String league) {
        return csv.export(fixtures.upcoming(league));
    }
}
