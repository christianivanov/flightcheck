package io.github.christianivanov.flightcheck.junit.example;

import io.github.christianivanov.flightcheck.junit.FlightcheckScenario;
import io.github.christianivanov.flightcheck.junit.ScenarioStep;
import java.util.ArrayList;
import java.util.List;

/**
 * A minimal scenario without any framework: what a project would write, here run by
 * {@code EndToEndTest} through the JUnit engine.
 */
@FlightcheckScenario(warmup = 500, iterations = 4_000)
public class OrderSummaryScenario {

    /** Keeps results observable, so the JIT cannot remove the work. */
    public static volatile Object sink;

    private final List<Integer> lineAmounts = new ArrayList<>();

    public OrderSummaryScenario() {
        for (int i = 0; i < 64; i++) {
            lineAmounts.add(i * 100);
        }
    }

    @ScenarioStep
    void summarizeOrder() {
        sink = OrderSummary.describe(lineAmounts);
    }

    /** The "application code" under test. */
    public static final class OrderSummary {

        private OrderSummary() {
        }

        static String describe(List<Integer> amounts) {
            var text = new StringBuilder(1024);
            for (int amount : amounts) {
                text.append(amount).append(',');
            }
            return text.toString();
        }
    }
}
