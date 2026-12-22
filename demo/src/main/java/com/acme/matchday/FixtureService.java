package com.acme.matchday;

import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FixtureService {

    private final FixtureRepository fixtures;

    FixtureService(FixtureRepository fixtures) {
        this.fixtures = fixtures;
    }

    @Transactional(readOnly = true)
    public List<FixtureSummary> upcoming(String league) {
        return fixtures.findByLeagueOrderByKickOff(league).stream().map(FixtureSummary::of).toList();
    }
}
