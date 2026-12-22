package com.acme.matchday;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class FixtureCsvTest {

    private static final LocalDateTime KICK_OFF = LocalDateTime.of(2027, 1, 1, 20, 0);

    @Test
    void writesOneLinePerFixture() {
        var season = IntStream.rangeClosed(1, 380).mapToObj(FixtureCsvTest::fixture).toList();

        String csv = new FixtureCsv().export(season);

        assertThat(csv.lines()).hasSize(381);
        assertThat(csv).startsWith("home,away,kick-off,odds\nHome 1,Away 1,2027-01-01T20:00,[1.5]\n");
    }

    private static FixtureSummary fixture(int number) {
        return new FixtureSummary("Home " + number, "Away " + number, KICK_OFF, List.of(new BigDecimal("1.5")));
    }
}
