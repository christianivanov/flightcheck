package io.github.christianivanov.flightcheck.junit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Marks a class as a flightcheck performance scenario. Each {@link ScenarioStep} method in it runs
 * {@link #warmup()} times unrecorded, then {@link #iterations()} times inside a JFR recording.
 *
 * <pre>{@code
 * @SpringBootTest(webEnvironment = RANDOM_PORT)
 * @FlightcheckScenario(warmup = 200, iterations = 2000)
 * class UpcomingFixturesScenario {
 *
 *     @Autowired TestRestTemplate http;
 *
 *     @ScenarioStep
 *     void listUpcomingFixtures() {
 *         http.getForObject("/fixtures/upcoming?league=laliga", String.class);
 *     }
 * }
 * }</pre>
 *
 * <p>Scenarios carry the JUnit tag {@value #TAG}. Exclude it from your regular test run and
 * include it only when flightcheck runs them; the README shows the Maven and Gradle setup.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Tag(FlightcheckScenario.TAG)
@ExtendWith(FlightcheckExtension.class)
public @interface FlightcheckScenario {

    /** JUnit tag carried by every scenario. */
    String TAG = "flightcheck";

    /** Unrecorded runs before the recording starts, to let the JIT and caches settle. */
    int warmup() default 100;

    /** Recorded runs. Every metric is divided by this number. */
    int iterations() default 1000;

    /** Threads that share the iterations. With more than one, the step must be thread-safe. */
    int threads() default 1;

    /** Run the iterations on virtual threads instead of platform threads. */
    boolean virtualThreads() default false;

    /**
     * JFR settings to record with instead of the bundled ones: a file path, or
     * {@code classpath:path/to/settings.jfc}.
     */
    String settings() default "";
}
