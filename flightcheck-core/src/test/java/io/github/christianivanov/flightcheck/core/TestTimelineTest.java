package io.github.christianivanov.flightcheck.core;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.christianivanov.flightcheck.core.RecordingHeader.TestExecution;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class TestTimelineTest {

    private static final long MAIN = 1;
    private static final long WORKER = 2;
    private static final long OTHER = 3;

    @Test
    void placesAnEventInTheTestRunningAtThatMoment() {
        var timeline = new TestTimeline(List.of(
                execution("B.second", MAIN, 20, 30),
                execution("A.first", MAIN, 0, 10)));

        assertThat(timeline.testAt(at(5), MAIN)).hasValue("A.first");
        assertThat(timeline.testAt(at(20), OTHER)).hasValue("B.second");
        assertThat(timeline.testAt(at(30), MAIN)).hasValue("B.second");
    }

    @Test
    void leavesOutWhatHappensBetweenTests() {
        var timeline = new TestTimeline(List.of(execution("A.first", MAIN, 0, 10), execution("B.second", MAIN, 20, 30)));

        assertThat(timeline.testAt(at(15), MAIN)).isEmpty();
        assertThat(timeline.testAt(at(-1), MAIN)).isEmpty();
        assertThat(timeline.testAt(at(31), MAIN)).isEmpty();
    }

    @Test
    void picksTheTestOnTheEventsThreadWhenTestsRunInParallel() {
        var timeline = new TestTimeline(List.of(
                execution("A.slow", MAIN, 0, 100),
                execution("B.quick", WORKER, 40, 50)));

        assertThat(timeline.testAt(at(45), WORKER)).hasValue("B.quick");
        assertThat(timeline.testAt(at(45), MAIN)).hasValue("A.slow");
        assertThat(timeline.testAt(at(45), OTHER)).as("no way to choose").isEmpty();
        assertThat(timeline.testAt(at(45), TestTimeline.NO_THREAD)).isEmpty();
        assertThat(timeline.testAt(at(60), OTHER)).as("only one running again").hasValue("A.slow");
    }

    @Test
    void findsALongTestThatStartedBeforeShorterOnes() {
        var timeline = new TestTimeline(List.of(
                execution("A.long", MAIN, 0, 1_000),
                execution("B.short", WORKER, 10, 20),
                execution("C.short", WORKER, 30, 40)));

        assertThat(timeline.testAt(at(500), OTHER)).hasValue("A.long");
    }

    @Test
    void treatsOverlappingRunsOfTheSameTestAsThatTest() {
        var timeline = new TestTimeline(List.of(
                execution("A.repeated", MAIN, 0, 10),
                execution("A.repeated", WORKER, 5, 15)));

        assertThat(timeline.testAt(at(7), OTHER)).hasValue("A.repeated");
    }

    private static TestExecution execution(String test, long thread, long startMillis, long endMillis) {
        return new TestExecution(test, thread, at(startMillis), at(endMillis), 0);
    }

    private static Instant at(long millis) {
        return Instant.ofEpochMilli(1_000_000 + millis);
    }
}
