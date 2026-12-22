package com.acme.matchday;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class FixtureServiceTest {

    @Autowired
    FixtureService fixtures;

    @Test
    void listsUpcomingFixturesWithTheirOdds() {
        var upcoming = fixtures.upcoming("laliga");

        assertThat(upcoming).hasSize(20);
        assertThat(upcoming).allSatisfy(fixture -> assertThat(fixture.prices()).hasSize(3));
        assertThat(upcoming.getFirst().homeTeam()).isEqualTo("Home 1");
    }

    @Test
    void findsNothingInAnUnknownLeague() {
        assertThat(fixtures.upcoming("unknown")).isEmpty();
    }
}
