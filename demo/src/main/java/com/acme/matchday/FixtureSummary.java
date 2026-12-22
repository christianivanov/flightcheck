package com.acme.matchday;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** What the API and the export show of a fixture. */
public record FixtureSummary(String homeTeam, String awayTeam, LocalDateTime kickOff, List<BigDecimal> prices) {

    static FixtureSummary of(Fixture fixture) {
        var prices = fixture.getOdds().stream().map(Odds::getPrice).toList();
        return new FixtureSummary(fixture.getHomeTeam(), fixture.getAwayTeam(), fixture.getKickOff(), prices);
    }
}
