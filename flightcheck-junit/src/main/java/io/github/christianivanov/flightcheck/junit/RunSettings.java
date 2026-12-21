package io.github.christianivanov.flightcheck.junit;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.extension.ExtensionConfigurationException;

/**
 * Where a recording goes. {@code flightcheck run} sets these as environment variables; each can
 * also be given as a JUnit configuration parameter or JVM system property.
 *
 * @param label     {@code base} or {@code head}: which side of the comparison this run is
 * @param run       number of this run on its side, from 1
 * @param outputDir directory that holds the {@code <label>/<scenario>/run-<n>.jfr} tree
 */
record RunSettings(String label, int run, Path outputDir) {

    static final String LABEL_ENV = "FLIGHTCHECK_LABEL";
    static final String RUN_ENV = "FLIGHTCHECK_RUN";
    static final String OUTPUT_DIR_ENV = "FLIGHTCHECK_OUTPUT_DIR";
    static final String TESTS_ENV = "FLIGHTCHECK_TESTS";

    static final String LABEL_PARAMETER = "flightcheck.label";
    static final String RUN_PARAMETER = "flightcheck.run";
    static final String OUTPUT_DIR_PARAMETER = "flightcheck.outputDir";
    static final String TESTS_PARAMETER = "flightcheck.tests";

    /**
     * Reads the settings, environment variables first, for a scenario: one must record.
     *
     * @param env        environment lookup
     * @param parameters JUnit configuration parameter lookup
     */
    static RunSettings resolve(Function<String, String> env, Function<String, Optional<String>> parameters) {
        return find(env, parameters)
                .orElseThrow(() -> new ExtensionConfigurationException(
                        "flightcheck scenarios record a side of a comparison, but no side was given. "
                                + "Run them with `flightcheck run`, or set " + LABEL_ENV + "=base|head "
                                + "(or -D" + LABEL_PARAMETER + "=...). To keep them out of your regular "
                                + "build, exclude the JUnit tag '" + FlightcheckScenario.TAG + "'."));
    }

    /** Reads the settings, environment variables first; empty when no side was given, so nothing records. */
    static Optional<RunSettings> find(Function<String, String> env, Function<String, Optional<String>> parameters) {
        var givenLabel = lookup(env, parameters, LABEL_ENV, LABEL_PARAMETER);
        if (givenLabel.isEmpty()) {
            return Optional.empty();
        }
        String label = givenLabel.get();
        if (!label.matches("[A-Za-z0-9._-]+")) {
            throw new ExtensionConfigurationException(
                    LABEL_ENV + " must be a simple name such as base or head, not '" + label + "'");
        }

        int run = lookup(env, parameters, RUN_ENV, RUN_PARAMETER)
                .map(RunSettings::parseRun)
                .orElse(1);
        Path outputDir = lookup(env, parameters, OUTPUT_DIR_ENV, OUTPUT_DIR_PARAMETER)
                .map(Path::of)
                .orElseGet(RunSettings::defaultOutputDir);
        return Optional.of(new RunSettings(label, run, outputDir));
    }

    private static int parseRun(String value) {
        try {
            int run = Integer.parseInt(value);
            if (run >= 1) {
                return run;
            }
        } catch (NumberFormatException e) {
            // Not a number at all: reported below, like a number below 1.
        }
        throw new ExtensionConfigurationException(RUN_ENV + " must be a positive number, not '" + value + "'");
    }

    /** {@code target/flightcheck} in a Maven project, {@code build/flightcheck} otherwise. */
    private static Path defaultOutputDir() {
        return Files.exists(Path.of("pom.xml")) ? Path.of("target", "flightcheck") : Path.of("build", "flightcheck");
    }

    Path recordingFile(String scenario) {
        return outputDir.resolve(label).resolve(scenario).resolve("run-" + run + ".jfr");
    }

    /**
     * Where a recording of tests goes. One run can produce several, one per test JVM and per test
     * plan, so {@code suffix} tells them apart.
     */
    Path testRecordingFile(String suffix) {
        return outputDir.resolve(label).resolve("tests").resolve("run-" + run + "-" + suffix + ".jfr");
    }

    /** Whether to record ordinary tests: on unless {@value #TESTS_ENV} or {@value #TESTS_PARAMETER} is false. */
    static boolean recordsTests(Function<String, String> env, Function<String, Optional<String>> parameters) {
        return lookup(env, parameters, TESTS_ENV, TESTS_PARAMETER)
                .map(value -> !value.equalsIgnoreCase("false"))
                .orElse(true);
    }

    private static Optional<String> lookup(
            Function<String, String> env,
            Function<String, Optional<String>> parameters,
            String envName,
            String parameter) {
        return Optional.ofNullable(env.apply(envName))
                .or(() -> parameters.apply(parameter))
                .map(String::strip)
                .filter(value -> !value.isEmpty());
    }
}
