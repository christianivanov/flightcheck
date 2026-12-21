package io.github.christianivanov.flightcheck.junit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import io.github.christianivanov.flightcheck.core.AppPackages;
import io.github.christianivanov.flightcheck.core.MetricId;
import io.github.christianivanov.flightcheck.core.Normalization;
import io.github.christianivanov.flightcheck.core.SnapshotReader;
import io.github.christianivanov.flightcheck.junit.example.OrderSummaryScenario;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.testkit.engine.EngineTestKit;

/** A scenario run through the JUnit engine produces a recording that core can measure. */
class EndToEndTest {

    @TempDir
    Path out;

    @Test
    void scenarioRecordingYieldsPerIterationMetricsOnTheApplicationCode() throws Exception {
        EngineTestKit.engine("junit-jupiter")
                .selectors(selectClass(OrderSummaryScenario.class))
                .configurationParameter(RunSettings.LABEL_PARAMETER, "base")
                .configurationParameter(RunSettings.OUTPUT_DIR_PARAMETER, out.toString())
                .execute()
                .testEvents()
                .assertStatistics(s -> s.succeeded(1));

        var file = out.resolve("base/OrderSummaryScenario.summarizeOrder/run-1.jfr");
        var snapshot = new SnapshotReader(AppPackages.parse(OrderSummaryScenario.class.getPackageName())).read(file);

        assertThat(snapshot.meta().scenarios()).containsExactly("OrderSummaryScenario.summarizeOrder");
        assertThat(snapshot.meta().iterations()).isEqualTo(4_000);
        assertThat(snapshot.meta().normalization()).isEqualTo(Normalization.PER_ITERATION);
        // A 1 KiB builder plus its String copy: a couple of KiB per iteration, attributed to our code.
        assertThat(snapshot.global(MetricId.ALLOC_BYTES))
                .hasValueSatisfying(bytes -> assertThat(bytes).isBetween(1_000.0, 20_000.0));
        assertThat(snapshot.frames(MetricId.ALLOC_BYTES).keySet())
                .anySatisfy(frame ->
                        assertThat(frame.displayName()).isEqualTo("OrderSummaryScenario$OrderSummary.describe"));
    }
}
