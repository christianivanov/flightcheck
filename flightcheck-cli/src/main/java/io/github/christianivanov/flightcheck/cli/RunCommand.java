package io.github.christianivanov.flightcheck.cli;

import io.github.christianivanov.flightcheck.cli.Analysis.OutputFormat;
import io.github.christianivanov.flightcheck.cli.RunSchedule.Side;
import io.github.christianivanov.flightcheck.diff.DiffConfig;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/**
 * {@code flightcheck run}: records the tests of two commits and compares them, in one command.
 *
 * <p>Both commits are checked out in temporary git worktrees, so the current checkout is never
 * touched. The project's test command then runs on each side in turn (see {@link RunSchedule}),
 * every run a fresh build with fresh JVMs, while the flightcheck JUnit listener records it. Last,
 * the two sides are compared and the findings related to the diff between the commits.
 */
@Command(
        name = "run",
        mixinStandardHelpOptions = true,
        sortOptions = false,
        description = {
            "Records the tests of base and head, interleaved, in fresh JVMs, then compares them.",
            "Your project needs flightcheck-junit as a test dependency on both sides. "
                    + "Head is a commit: uncommitted changes are not part of it."
        })
final class RunCommand implements Callable<Integer> {

    /** Names of the settings the flightcheck JUnit listener reads, see flightcheck-junit's RunSettings. */
    static final String LABEL_ENV = "FLIGHTCHECK_LABEL";

    static final String RUN_ENV = "FLIGHTCHECK_RUN";
    static final String OUTPUT_DIR_ENV = "FLIGHTCHECK_OUTPUT_DIR";

    static final String DIFF_FILE = "pr.diff";
    private static final int LOG_LINES_ON_FAILURE = 40;

    @Spec
    CommandSpec spec;

    @Option(
            names = "--base",
            paramLabel = "<ref>",
            defaultValue = "main",
            description = "Branch or commit to compare against. Its common ancestor with head is what gets measured "
                    + "(default: ${DEFAULT-VALUE}).")
    String baseRef;

    @Option(
            names = "--head",
            paramLabel = "<ref>",
            defaultValue = "HEAD",
            description = "Branch or commit with the changes (default: ${DEFAULT-VALUE}).")
    String headRef;

    @Option(
            names = "--runs",
            paramLabel = "<n>",
            defaultValue = "6",
            description = "Runs per side, each in fresh JVMs (default: ${DEFAULT-VALUE}).")
    int runs;

    @Option(
            names = "--command",
            paramLabel = "<command>",
            description = "Command that runs your tests. Default: ./mvnw -B -ntp test, or mvn without a wrapper.")
    String command;

    @Option(
            names = "--project-dir",
            paramLabel = "<dir>",
            defaultValue = ".",
            description = "Directory to run the tests in, anywhere in the git repository (default: current directory).")
    Path projectDir;

    @Mixin
    AnalysisOptions options;

    @Option(
            names = "--output-dir",
            paramLabel = "<dir>",
            description = "Where recordings, logs and reports go. Default: target/flightcheck in a Maven project, "
                    + "build/flightcheck otherwise. Earlier recordings there are replaced.")
    Path outputDir;

    @Option(
            names = "--base-label",
            paramLabel = "<name>",
            description = "Name of the base side in the report. Default: the base ref.")
    String baseLabel;

    @Option(
            names = "--head-label",
            paramLabel = "<name>",
            description = "Name of the head side in the report. Default: the head branch.")
    String headLabel;

    private PrintWriter out;

    /** The two commits to record, and their names in the report. */
    private record Commits(String base, String head, String baseName, String headName) {}

    @Override
    public Integer call() throws IOException, InterruptedException {
        out = spec.commandLine().getOut();
        validateOptions();
        var testCommand = testCommand();
        Git git = resolve(() -> Git.containing(projectDir));
        var commits = commitsToCompare(git);
        Path results = resultsDir();
        clearEarlierRun(results);
        printPlan(commits, testCommand);

        Path workspace = Files.createTempDirectory("flightcheck-");
        try (var baseTree = git.addWorktree(workspace.resolve("base"), commits.base());
                var headTree = git.addWorktree(workspace.resolve("head"), commits.head())) {
            Path project = git.pathInRepository(projectDir);
            var projectDirs = Map.of(
                    Side.BASE, baseTree.root().resolve(project),
                    Side.HEAD, headTree.root().resolve(project));
            record(testCommand, projectDirs, results);
            requireRecordings(results);

            var analysis = analyze(git, commits, headTree, results)
                    .explainedBy(options.explainer(), spec.commandLine().getErr());
            var written = analysis.write(results, EnumSet.allOf(OutputFormat.class));
            out.println(analysis.summary() + " Report: "
                    + written.stream().map(Path::toString).collect(Collectors.joining(", ")));
            out.flush();
            return analysis.exitCode(options.failOn);
        } finally {
            deleteRecursively(workspace);
        }
    }

    private void validateOptions() {
        int minRuns = DiffConfig.defaults().minRuns();
        if (runs < minRuns) {
            throw usageError(
                    "--runs must be at least " + minRuns + ": with fewer, no difference could ever be significant");
        }
        if (!Files.isDirectory(projectDir)) {
            throw usageError("Not a directory: " + projectDir);
        }
        options.validate(spec.commandLine());
    }

    private TestCommand testCommand() {
        if (command != null) {
            return new TestCommand(command);
        }
        return TestCommand.detect(projectDir)
                .orElseThrow(() -> usageError(
                        "No Maven build in " + projectDir.toAbsolutePath().normalize()
                                + ". Pass --command with the command that runs your tests."));
    }

    /** Head as given; base is where head branched off from it, so that later changes to base are not charged to head. */
    private Commits commitsToCompare(Git git) throws IOException {
        String head = resolve(() -> git.commit(headRef));
        String base = resolve(() -> git.mergeBase(git.commit(baseRef), head));
        String baseName = baseLabel != null ? baseLabel : baseRef;
        return new Commits(base, head, baseName, headName(git));
    }

    /** The head label if given; otherwise the head ref, or the current branch when that ref is HEAD. */
    private String headName(Git git) throws IOException {
        if (headLabel != null) {
            return headLabel;
        }
        return headRef.equals("HEAD") ? git.currentBranch() : headRef;
    }

    private void printPlan(Commits commits, TestCommand testCommand) {
        out.printf(
                "flightcheck: %s (%s) against %s (%s), %d runs each%n",
                commits.headName(), shortId(commits.head()), commits.baseName(), shortId(commits.base()), runs);
        out.printf("  tests: %s%n", testCommand);
        out.flush();
    }

    /** Runs the test command on both sides, in {@link RunSchedule} order, recording into {@code results}. */
    private void record(TestCommand testCommand, Map<Side, Path> projects, Path results)
            throws IOException, InterruptedException {
        for (var run : new RunSchedule(runs).runs()) {
            Path log = results.resolve("logs").resolve(run.side().label() + "-run-" + run.number() + ".log");
            var environment = Map.of(
                    LABEL_ENV, run.side().label(),
                    RUN_ENV, Integer.toString(run.number()),
                    OUTPUT_DIR_ENV, results.toString());

            out.printf("  %s run %d/%d ... ", run.side().label(), run.number(), runs);
            out.flush();
            long started = System.nanoTime();
            int exitCode = testCommand.run(projects.get(run.side()), environment, log);
            if (exitCode != 0) {
                out.println("failed");
                out.flush();
                printEndOf(log);
                throw new IOException("The tests failed on " + run.side().label() + ", run " + run.number()
                        + " (exit code " + exitCode + "). Full log: " + log);
            }
            out.println(seconds(Duration.ofNanos(System.nanoTime() - started)));
            out.flush();
        }
    }

    /** Fails with a hint when a side recorded nothing, which usually means flightcheck-junit is missing there. */
    private static void requireRecordings(Path results) throws IOException {
        for (Side side : Side.values()) {
            if (!hasRecordings(results.resolve(side.label()))) {
                throw new IOException("The tests ran but recorded nothing on " + side.label() + ". "
                        + "Is flightcheck-junit a test dependency of the project on both sides?");
            }
        }
    }

    private static boolean hasRecordings(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (var files = Files.walk(dir)) {
            return files.anyMatch(file -> file.getFileName().toString().endsWith(".jfr"));
        }
    }

    /** Compares the recorded sides and relates the findings to the diff between the commits, kept as {@value #DIFF_FILE}. */
    private Analysis analyze(Git git, Commits commits, Git.Worktree headTree, Path results) throws IOException {
        String diff = git.diff(commits.base(), commits.head());
        Files.writeString(results.resolve(DIFF_FILE), diff, StandardCharsets.UTF_8);
        var changes = new Analysis.Changes(diff, headTree.root(), options.sourceRoots);
        return Analysis.of(
                results.resolve(Side.BASE.label()),
                results.resolve(Side.HEAD.label()),
                options,
                Optional.of(changes),
                commits.baseName(),
                commits.headName());
    }

    private void printEndOf(Path log) throws IOException {
        List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
        var err = spec.commandLine().getErr();
        err.println("Last lines of " + log + ":");
        lines.subList(Math.max(0, lines.size() - LOG_LINES_ON_FAILURE), lines.size())
                .forEach(line -> err.println("  " + line));
        err.flush();
    }

    // ---------------------------------------------------------------- results directory

    /** Absolute, because the tests run in other directories and write their recordings here. */
    private Path resultsDir() {
        if (outputDir != null) {
            return outputDir.toAbsolutePath().normalize();
        }
        boolean maven = Files.exists(projectDir.resolve("pom.xml"));
        return projectDir
                .resolve(maven ? "target" : "build")
                .resolve("flightcheck")
                .toAbsolutePath()
                .normalize();
    }

    /**
     * Removes what an earlier run left in the results directory: its recordings would mix with
     * these, and its report would pass for this run's if this one fails.
     */
    private static void clearEarlierRun(Path results) throws IOException {
        for (Side side : Side.values()) {
            deleteRecursively(results.resolve(side.label()));
        }
        deleteRecursively(results.resolve("logs"));
        for (String file : List.of(DIFF_FILE, Analysis.MARKDOWN_FILE, Analysis.JSON_FILE)) {
            Files.deleteIfExists(results.resolve(file));
        }
        Files.createDirectories(results);
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var paths = Files.walk(dir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    // ---------------------------------------------------------------- small helpers

    /** A git lookup whose failure means the user named something that does not exist: a usage error. */
    private interface GitLookup<T> {
        T get() throws IOException;
    }

    private <T> T resolve(GitLookup<T> lookup) throws IOException {
        try {
            return lookup.get();
        } catch (Git.GitException e) {
            throw usageError(e.getMessage());
        }
    }

    private static String shortId(String commit) {
        return commit.substring(0, Math.min(7, commit.length()));
    }

    private static String seconds(Duration duration) {
        return String.format(Locale.ROOT, "%.1f s", duration.toMillis() / 1000.0);
    }

    private ParameterException usageError(String message) {
        return new ParameterException(spec.commandLine(), message);
    }
}
