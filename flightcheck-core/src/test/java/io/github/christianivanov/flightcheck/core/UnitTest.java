package io.github.christianivanov.flightcheck.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UnitTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            BYTES | 512        | 512 B
            BYTES | 1536       | 1.5 KiB
            BYTES | 3145728    | 3.0 MiB
            NANOS | 800        | 800 ns
            NANOS | 2500       | 2.5 µs
            NANOS | 3200000    | 3.20 ms
            NANOS | 1500000000 | 1.50 s
            COUNT | 21         | 21
            COUNT | 0.5        | 0.50
            RATIO | 0.125      | 12.5 %
            """)
    void formatsValuesForHumans(Unit unit, double value, String expected) {
        assertThat(unit.format(value)).isEqualTo(expected);
    }
}
