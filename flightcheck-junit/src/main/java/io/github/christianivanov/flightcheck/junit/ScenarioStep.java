package io.github.christianivanov.flightcheck.junit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.Test;

/**
 * One measured unit of work in a {@link FlightcheckScenario}: a single request, a single business
 * operation. It is a JUnit test, so {@code @BeforeEach}, {@code @AfterEach} and parameter
 * injection work as usual; they run once around all the iterations, not around each one.
 *
 * <p>Its scenario name is {@code ClassName.methodName}, and the recording is written to
 * {@code <output dir>/<label>/<ClassName.methodName>/run-<n>.jfr}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Test
public @interface ScenarioStep {
}
