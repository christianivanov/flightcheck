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

    static final String LABEL_PARAMETER = "flightcheck.label";
    static final String RUN_PARAMETER = "flightcheck.run";
    static final String OUTPUT_DIR_PARAMETER = "flightcheck.outputDir";

    /**
     * Reads the settings, environment variables first.
     *
     * @param env        environment lookup
     * @param parameters JUnit configuration parameter lookup
     */
    static RunSettings resolve(Function<String, String> env, Function<String, Optional<String>> parameters) {
        String label = lookup(env, parameters, LABEL_ENV, LABEL_PARAMETER)
                .orElseThrow(() -> new ExtensionConfigurationException(
                        "flightcheck scenarios record a side of a comparison, but no side was given. "
                                + "Run them with `flightcheck run`, or set " + LABEL_ENV + "=base|head "
                                + "(or -D" + LABEL_PARAMETER + "=...). To keep them out of your regular "
                                + "build, exclude the JUnit tag '" + FlightcheckScenario.TAG + "'."));
        if (!label.matches("[A-Za-z0-9._-]+")) {
            throw new ExtensionConfigurationException(
                    LABEL_ENV + " must be a simple name such as base or head, not '" + label + "'");
        }

        int run = lookup(env, parameters, RUN_ENV, RUN_PARAMETER).map(value -> {
            try {
                int parsed = Integer.parseInt(value);
                if (parsed < 1) {
                    throw new NumberFormatException();
                }
                return parsed;
            } catch (NumberFormatException e) {
                throw new ExtensionConfigurationException(RUN_ENV + " must be a positive number, not '" + value + "'");
            }
        }).orElse(1);

        Path outputDir = lookup(env, parameters, OUTPUT_DIR_ENV, OUTPUT_DIR_PARAMETER)
                .map(Path::of)
                .orElseGet(RunSettings::defaultOutputDir);
        return new RunSettings(label, run, outputDir);
    }

    /** {@code target/flightcheck} in a Maven project, {@code build/flightcheck} otherwise. */
    private static Path defaultOutputDir() {
        return Files.exists(Path.of("pom.xml")) ? Path.of("target", "flightcheck") : Path.of("build", "flightcheck");
    }

    Path recordingFile(String scenario) {
        return outputDir.resolve(label).resolve(scenario).resolve("run-" + run + ".jfr");
    }

    private static Optional<String> lookup(
            Function<String, String> env, Function<String, Optional<String>> parameters, String envName, String parameter) {
        return Optional.ofNullable(env.apply(envName))
                .or(() -> parameters.apply(parameter))
                .map(String::strip)
                .filter(value -> !value.isEmpty());
    }
}
