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
import java.util.stream.Collectors;

/** Loads one side of a comparison: {@code <side dir>/<scenario>/run-<n>.jfr}. */
public final class RecordingSet {

    private static final Pattern RUN_NUMBER = Pattern.compile("run-(\\d+)\\.jfr");

    private RecordingSet() {
    }

    /**
     * Reads every recording under {@code sideDir}, grouped by scenario. The scenario of a file is
     * the name of its directory; files directly in {@code sideDir} belong to a scenario named after
     * {@code sideDir} itself. Runs are ordered by run number.
     */
    public static Map<String, List<MetricSnapshot>> load(Path sideDir, SnapshotReader reader) throws IOException {
        if (!Files.isDirectory(sideDir)) {
            throw new NoSuchFileException(sideDir.toString(), null, "not a directory of recordings");
        }
        List<Path> files;
        try (var walk = Files.walk(sideDir)) {
            files = walk.filter(p -> p.getFileName().toString().endsWith(".jfr")).filter(Files::isRegularFile)
                    .sorted(Comparator.comparing((Path p) -> p.getParent().toString()).thenComparing(RecordingSet::runNumber)
                            .thenComparing(Path::toString))
                    .toList();
        }
        Map<String, List<Path>> byScenario = files.stream().collect(Collectors.groupingBy(
                file -> scenarioOf(sideDir, file), TreeMap::new, Collectors.toList()));

        var result = new TreeMap<String, List<MetricSnapshot>>();
        for (var entry : byScenario.entrySet()) {
            var snapshots = new ArrayList<MetricSnapshot>();
            try {
                entry.getValue().parallelStream().map(file -> read(reader, file)).forEachOrdered(snapshots::add);
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
            result.put(entry.getKey(), List.copyOf(snapshots));
        }
        return result;
    }

    private static MetricSnapshot read(SnapshotReader reader, Path file) {
        try {
            return reader.read(file);
        } catch (IOException e) {
            throw new UncheckedIOException(new IOException("Cannot read " + file + ": " + e.getMessage(), e));
        }
    }

    private static String scenarioOf(Path sideDir, Path file) {
        Path parent = file.getParent();
        Path name = parent.equals(sideDir) ? sideDir.toAbsolutePath().normalize().getFileName() : parent.getFileName();
        return name == null ? "recording" : name.toString();
    }

    private static long runNumber(Path file) {
        var matcher = RUN_NUMBER.matcher(file.getFileName().toString());
        return matcher.matches() ? Long.parseLong(matcher.group(1)) : Long.MAX_VALUE;
    }
}
