package io.github.christianivanov.flightcheck.diff;

import io.github.christianivanov.flightcheck.core.MetricSnapshot;
import io.github.christianivanov.flightcheck.core.SnapshotReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Loads one side of a comparison: every {@code .jfr} file under a directory, grouped by scenario
 * and ordered by run number.
 *
 * <p>Two layouts are understood, and can be mixed:
 * <ul>
 *   <li>{@code <side>/<scenario>/run-<n>.jfr}: one scenario per recording, as the
 *       {@code @FlightcheckScenario} extension writes them. The scenario is the directory's name;
 *       files directly in {@code <side>} belong to a scenario named after {@code <side>} itself.</li>
 *   <li>{@code <side>/tests/run-<n>-<suffix>.jfr}: a whole test suite per recording, as the JUnit
 *       listener writes them. Every test is a scenario of its own. A run can be spread over
 *       several files, one per test JVM.</li>
 * </ul>
 */
public final class RecordingSet {

    private static final Pattern RUN_NUMBER = Pattern.compile("run-(\\d+)(-.*)?\\.jfr");

    private RecordingSet() {}

    public static Map<String, List<MetricSnapshot>> load(Path sideDir, SnapshotReader reader) throws IOException {
        if (!Files.isDirectory(sideDir)) {
            throw new NoSuchFileException(sideDir.toString(), null, "not a directory of recordings");
        }
        List<Path> files;
        try (var walk = Files.walk(sideDir)) {
            files = walk.filter(path -> path.getFileName().toString().endsWith(".jfr"))
                    .filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(RecordingSet::runNumber).thenComparing(Path::toString))
                    .toList();
        }

        List<Map<String, MetricSnapshot>> recordings;
        try {
            recordings = files.parallelStream()
                    .map(file -> read(reader, file, scenarioOf(sideDir, file)))
                    .toList();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }

        var byScenario = new TreeMap<String, List<MetricSnapshot>>();
        for (var recording : recordings) {
            recording.forEach((scenario, snapshot) ->
                    byScenario.computeIfAbsent(scenario, s -> new ArrayList<>()).add(snapshot));
        }
        byScenario.replaceAll((scenario, runs) -> List.copyOf(runs));
        return byScenario;
    }

    private static Map<String, MetricSnapshot> read(SnapshotReader reader, Path file, String scenario) {
        try {
            return reader.readAll(file, scenario);
        } catch (IOException e) {
            throw new UncheckedIOException(new IOException("Cannot read " + file + ": " + e.getMessage(), e));
        }
    }

    /** The scenario of a recording that holds a single one: the name of its directory. */
    private static String scenarioOf(Path sideDir, Path file) {
        Path parent = file.getParent();
        Path name =
                parent.equals(sideDir) ? sideDir.toAbsolutePath().normalize().getFileName() : parent.getFileName();
        return name == null ? "recording" : name.toString();
    }

    private static long runNumber(Path file) {
        var matcher = RUN_NUMBER.matcher(file.getFileName().toString());
        return matcher.matches() ? Long.parseLong(matcher.group(1)) : Long.MAX_VALUE;
    }
}
