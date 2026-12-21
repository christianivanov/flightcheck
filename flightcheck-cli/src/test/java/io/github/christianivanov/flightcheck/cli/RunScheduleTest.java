package io.github.christianivanov.flightcheck.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.christianivanov.flightcheck.cli.RunSchedule.Run;
import io.github.christianivanov.flightcheck.cli.RunSchedule.Side;
import org.junit.jupiter.api.Test;

class RunScheduleTest {

    @Test
    void sidesTakeTurnsAndEachRoundStartsWithTheSideThePreviousEndedWith() {
        assertThat(new RunSchedule(3).runs())
                .containsExactly(
                        new Run(Side.BASE, 1), new Run(Side.HEAD, 1),
                        new Run(Side.HEAD, 2), new Run(Side.BASE, 2),
                        new Run(Side.BASE, 3), new Run(Side.HEAD, 3));
    }

    @Test
    void anEvenNumberOfRunsPutsEachSideFirstEquallyOften() {
        var runs = new RunSchedule(6).runs();

        long baseFirst = 0;
        for (int i = 0; i < runs.size(); i += 2) {
            if (runs.get(i).side() == Side.BASE) {
                baseFirst++;
            }
        }
        assertThat(baseFirst).isEqualTo(3);
    }
}
