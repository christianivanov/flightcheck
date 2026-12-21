package io.github.christianivanov.flightcheck.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The command that runs a project's tests. {@code flightcheck run} starts it once per recorded
 * run, so every run gets fresh JVMs.
 *
 * @param commandLine a shell command line, such as {@code ./mvnw -B test}
 */
record TestCommand(String commandLine) {

    private static final boolean WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");

    /** Maven, through the project's wrapper when it has one; empty for any other build. */
    static Optional<TestCommand> detect(Path projectDir) {
        String wrapperFile = WINDOWS ? "mvnw.cmd" : "mvnw";
        if (Files.isRegularFile(projectDir.resolve(wrapperFile))) {
            String wrapper = WINDOWS ? wrapperFile : "./" + wrapperFile;
            return Optional.of(new TestCommand(wrapper + " -B -ntp test"));
        }
        if (Files.isRegularFile(projectDir.resolve("pom.xml"))) {
            return Optional.of(new TestCommand("mvn -B -ntp test"));
        }
        return Optional.empty();
    }

    /**
     * Runs the command and waits for it.
     *
     * @param environment variables added to this process's own
     * @param log         file that receives everything the command prints
     * @return the command's exit code
     */
    int run(Path workingDir, Map<String, String> environment, Path log) throws IOException, InterruptedException {
        Files.createDirectories(log.getParent());
        var process = new ProcessBuilder(shell())
                .directory(workingDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
        process.environment().putAll(environment);
        return process.start().waitFor();
    }

    private List<String> shell() {
        return WINDOWS ? List.of("cmd.exe", "/c", commandLine) : List.of("/bin/sh", "-c", commandLine);
    }

    @Override
    public String toString() {
        return commandLine;
    }
}
