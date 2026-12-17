package io.github.christianivanov.flightcheck.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FlightcheckTest {

    @TempDir
    Path tmp;

    @Test
    void bundledSettingsEnableTheIterationEventAndTheMetricEvents() {
        var settings = Flightcheck.configuration().getSettings();

        assertThat(settings)
                .containsEntry("flightcheck.Iteration#enabled", "true")
                .containsEntry("jdk.ObjectAllocationSample#enabled", "true")
                .containsEntry("jdk.JavaMonitorEnter#threshold", "1 ms")
                .containsEntry("jdk.SocketRead#threshold", "0 ms")
                .containsEntry("jdk.JavaExceptionThrow#enabled", "true");
    }

    @Test
    void eachClosedIterationIsRecordedOnceWithItsScenario() throws Exception {
        var file = tmp.resolve("iterations.jfr");
        try (var recording = new Recording(Flightcheck.configuration())) {
            recording.start();
            for (int i = 0; i < 3; i++) {
                var iteration = Flightcheck.iteration("checkout");
                iteration.close();
                iteration.close(); // a second close must not record a second iteration
            }
            recording.stop();
            recording.dump(file);
        }

        assertThat(iterationScenarios(file)).containsExactly("checkout", "checkout", "checkout");
    }

    @Test
    void rejectsBlankScenarioNames() {
        assertThatThrownBy(() -> Flightcheck.iteration(" "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Flightcheck.iteration(null))
                .isInstanceOf(NullPointerException.class);
    }

    private static List<String> iterationScenarios(Path file) throws Exception {
        assertThat(Files.size(file)).isPositive();
        var scenarios = new ArrayList<String>();
        for (RecordedEvent event : RecordingFile.readAllEvents(file)) {
            if (event.getEventType().getName().equals(Flightcheck.ITERATION_EVENT)) {
                scenarios.add(event.getString("scenario"));
            }
        }
        return scenarios;
    }
}
