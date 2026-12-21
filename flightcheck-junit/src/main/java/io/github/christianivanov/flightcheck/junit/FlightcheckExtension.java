package io.github.christianivanov.flightcheck.junit;

import io.github.christianivanov.flightcheck.api.Flightcheck;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.ParseException;
import jdk.jfr.Configuration;
import jdk.jfr.Recording;
import org.junit.jupiter.api.extension.ExtensionConfigurationException;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.junit.platform.commons.support.AnnotationSupport;
import org.junit.platform.commons.support.ReflectionSupport;

/**
 * Runs {@link ScenarioStep} methods as performance scenarios. Registered by
 * {@link FlightcheckScenario}; there is no need to use it directly.
 *
 * <p>A step is one JUnit invocation that loops internally, rather than one invocation per
 * iteration: that keeps JUnit's own per-test machinery (contexts, callbacks, listeners) out of
 * the recording, so the metrics describe the code under test.
 */
public final class FlightcheckExtension implements InvocationInterceptor {

    /** Report entry key under which the path of the written recording is published. */
    public static final String RECORDING_REPORT_KEY = "flightcheck.recording";

    @Override
    public void interceptTestMethod(
            Invocation<Void> invocation,
            ReflectiveInvocationContext<Method> invocationContext,
            ExtensionContext context)
            throws Throwable {
        Method method = invocationContext.getExecutable();
        if (!AnnotationSupport.isAnnotated(method, ScenarioStep.class)) {
            invocation.proceed();
            return;
        }
        // The step is driven from here; JUnit must not invoke it a second time.
        invocation.skip();

        var scenario = AnnotationSupport.findAnnotation(context.getRequiredTestClass(), FlightcheckScenario.class)
                .orElseThrow(() -> new ExtensionConfigurationException("@ScenarioStep " + method.getName()
                        + " must be in a class annotated with @FlightcheckScenario"));
        validate(scenario);
        var settings = RunSettings.resolve(System::getenv, context::getConfigurationParameter);
        var configuration = configuration(scenario.settings());

        String scenarioName = context.getRequiredTestClass().getSimpleName() + "." + method.getName();
        Object target = invocationContext.getTarget().orElse(null);
        Object[] arguments = invocationContext.getArguments().toArray();
        IterationRunner.Step step = () -> ReflectionSupport.invokeMethod(method, target, arguments);
        var runner = new IterationRunner(scenario.threads(), scenario.virtualThreads());

        runner.run(scenario.warmup(), null, step);

        Path file = settings.recordingFile(scenarioName);
        Files.createDirectories(file.getParent());
        try (var recording = new Recording(configuration)) {
            recording.setName("flightcheck " + scenarioName);
            recording.setToDisk(true);
            recording.start();
            runner.run(scenario.iterations(), scenarioName, step);
            recording.stop();
            recording.dump(file);
        }
        context.publishReportEntry(RECORDING_REPORT_KEY, file.toString());
    }

    private static void validate(FlightcheckScenario scenario) {
        if (scenario.warmup() < 0) {
            throw new ExtensionConfigurationException("warmup must be zero or more, not " + scenario.warmup());
        }
        if (scenario.iterations() < 1) {
            throw new ExtensionConfigurationException("iterations must be at least 1, not " + scenario.iterations());
        }
        if (scenario.threads() < 1) {
            throw new ExtensionConfigurationException("threads must be at least 1, not " + scenario.threads());
        }
    }

    private static Configuration configuration(String settings) throws IOException {
        if (settings.isBlank()) {
            return Flightcheck.configuration();
        }
        try {
            if (settings.startsWith("classpath:")) {
                String resource = settings.substring("classpath:".length()).replaceFirst("^/", "");
                var stream = Thread.currentThread().getContextClassLoader().getResourceAsStream(resource);
                if (stream == null) {
                    throw new ExtensionConfigurationException("JFR settings not found on the classpath: " + resource);
                }
                try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                    return Configuration.create(reader);
                }
            }
            return Configuration.create(Path.of(settings));
        } catch (ParseException e) {
            throw new ExtensionConfigurationException("Invalid JFR settings " + settings + ": " + e.getMessage(), e);
        }
    }
}
