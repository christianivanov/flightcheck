package io.github.christianivanov.flightcheck.cli;

import io.github.christianivanov.flightcheck.core.AppPackages;
import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.core.MetricId;
import io.github.christianivanov.flightcheck.core.MetricSnapshot;
import io.github.christianivanov.flightcheck.core.Normalization;
import io.github.christianivanov.flightcheck.core.SnapshotReader;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/** {@code flightcheck snapshot}: prints the metrics flightcheck extracts from one recording. */
@Command(
        name = "snapshot",
        mixinStandardHelpOptions = true,
        description = "Prints the metrics extracted from one JFR recording. Useful to check a scenario.")
final class SnapshotCommand implements Callable<Integer> {

    @Spec
    CommandSpec spec;

    @Parameters(paramLabel = "<file.jfr>", description = "Recording to read.")
    Path file;

    @Option(
            names = "--app-packages",
            paramLabel = "<packages>",
            description = "Comma-separated packages of your application, e.g. com.acme. "
                    + "Events are attributed to the first frame in them. "
                    + "Default: any class outside the JDK.")
    String appPackages = "";

    @Option(
            names = "--top",
            paramLabel = "<n>",
            defaultValue = "5",
            description = "Frames to show per metric (default: ${DEFAULT-VALUE}).")
    int top;

    @Override
    public Integer call() throws Exception {
        if (!Files.isRegularFile(file)) {
            throw new ParameterException(spec.commandLine(), "No such file: " + file);
        }
        var snapshot = new SnapshotReader(AppPackages.parse(appPackages)).read(file);
        print(snapshot, spec.commandLine().getOut());
        return 0;
    }

    private void print(MetricSnapshot snapshot, PrintWriter out) {
        var meta = snapshot.meta();
        boolean perIteration = meta.normalization() == Normalization.PER_ITERATION;
        String per = perIteration ? "per iteration" : "per second";

        out.printf("%s%n", meta.source());
        row(
                out,
                "scenario",
                meta.scenarios().isEmpty() ? "(no iteration markers)" : String.join(", ", meta.scenarios()));
        row(out, "iterations", perIteration ? Long.toString(meta.iterations()) : "none: values are per second");
        row(
                out,
                "measured",
                String.format(Locale.ROOT, "%.2f s", meta.measured().toMillis() / 1000.0));
        row(out, "jvm", meta.jvmVersion().isEmpty() ? "unknown" : Jvm.shortName(meta.jvmVersion()));
        if (meta.untimedEvents() > 0) {
            row(
                    out,
                    "note",
                    meta.untimedEvents() + " events had timestamps before the recording and were counted as measured");
        }
        if (!AppPackages.parse(appPackages).isConfigured()) {
            row(out, "note", "no --app-packages: libraries count as application code");
        }

        out.printf("%nGlobal, %s%n", per);
        for (MetricId metric : MetricId.values()) {
            if (!metric.hasGlobal()) {
                continue;
            }
            String value = snapshot.global(metric).map(metric.unit()::format).orElse("not recorded");
            out.printf("  %-16s %14s%n", metric.label(), value);
        }

        out.printf("%nTop application frames, %s%n", per);
        boolean any = false;
        for (MetricId metric : MetricId.values()) {
            var frames = snapshot.frames(metric);
            if (frames.isEmpty()) {
                continue;
            }
            any = true;
            out.printf("  %s%n", metric.label());
            var leaves = snapshot.leaves().getOrDefault(metric, Map.of());
            frames.entrySet().stream()
                    .sorted(Map.Entry.<FrameKey, Double>comparingByValue()
                            .reversed()
                            .thenComparing(Map.Entry.comparingByKey()))
                    .limit(top)
                    .forEach(e -> out.printf(
                            "    %12s  %s%s%n",
                            metric.unit().format(e.getValue()),
                            e.getKey().displayName(),
                            leafSuffix(e.getKey(), leaves.get(e.getKey()))));
        }
        if (!any) {
            out.println("  (none: no event went through application code)");
        }
        out.flush();
    }

    private static String leafSuffix(FrameKey frame, FrameKey leaf) {
        return leaf == null || leaf.equals(frame) ? "" : "  (in " + leaf.displayName() + ")";
    }

    private static void row(PrintWriter out, String key, String value) {
        out.printf("  %-11s %s%n", key, value);
    }
}
