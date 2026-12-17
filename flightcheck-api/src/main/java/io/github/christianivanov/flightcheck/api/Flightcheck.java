package io.github.christianivanov.flightcheck.api;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.util.Objects;
import jdk.jfr.Configuration;

/**
 * Entry point for code that drives a workload outside of the JUnit extension.
 *
 * <pre>{@code
 * try (var it = Flightcheck.iteration("upcoming-fixtures")) {
 *     client.get("/fixtures/upcoming");
 * }
 * }</pre>
 */
public final class Flightcheck {

    /** Name of the JFR event that marks one measured iteration. */
    public static final String ITERATION_EVENT = "flightcheck.Iteration";

    /**
     * Name of the JFR event that marks one execution of a test, written by the JUnit listener when
     * it records a whole test suite. Its fields are {@code test}, the test's name, and
     * {@code allocatedBytes}, what the test's thread allocated (negative if unknown).
     */
    public static final String TEST_EVENT = "flightcheck.Test";

    /** Classpath location of the bundled JFR settings. */
    public static final String SETTINGS_RESOURCE = "flightcheck.jfc";

    private Flightcheck() {
    }

    /**
     * Starts a measured iteration of {@code scenario}. Use it in try-with-resources: the iteration
     * ends when it is closed.
     */
    public static Iteration iteration(String scenario) {
        Objects.requireNonNull(scenario, "scenario");
        if (scenario.isBlank()) {
            throw new IllegalArgumentException("scenario must not be blank");
        }
        return new Iteration(scenario);
    }

    /** The JFR settings flightcheck is tuned for, ready for {@code new Recording(configuration)}. */
    public static Configuration configuration() {
        var stream = Flightcheck.class.getResourceAsStream(SETTINGS_RESOURCE);
        if (stream == null) {
            throw new IllegalStateException(SETTINGS_RESOURCE + " is missing from the classpath");
        }
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return Configuration.create(reader);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (ParseException e) {
            throw new IllegalStateException("Invalid bundled " + SETTINGS_RESOURCE, e);
        }
    }
}
