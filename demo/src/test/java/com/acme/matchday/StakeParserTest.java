package com.acme.matchday;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StakeParserTest {

    private final StakeParser parser = new StakeParser();

    @Test
    void readsAnAmount() {
        assertThat(parser.parse("12.50")).contains(new BigDecimal("12.50"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "ten", "-5", "1.234"})
    void rejectsAnythingElse(String text) {
        assertThat(parser.parse(text)).isEmpty();
    }
}
