package io.github.christianivanov.flightcheck.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.christianivanov.flightcheck.api.Flightcheck;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import jdk.jfr.Recording;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SnapshotCommandTest {

    static volatile Object sink;

    @TempDir
    Path tmp;

    @Test
    void printsScenarioGlobalsAndTopFrames() throws Exception {
        var file = tmp.resolve("run-1.jfr");
        try (var recording = new Recording(Flightcheck.configuration())) {
            recording.start();
            for (int i = 0; i < 50; i++) {
                try (var it = Flightcheck.iteration("checkout")) {
                    throwSome();
                }
            }
            recording.stop();
            recording.dump(file);
        }

        var result =
                run("snapshot", file.toString(), "--app-packages", getClass().getPackageName());

        assertThat(result.exitCode()).isZero();
        assertThat(result.out())
                .contains("scenario    checkout")
                .contains("iterations  50")
                .contains("Exceptions")
                .contains("SnapshotCommandTest.throwSome");
    }

    @Test
    void missingFileIsAUsageError() {
        var result = run("snapshot", tmp.resolve("nope.jfr").toString());

        assertThat(result.exitCode()).isEqualTo(Main.USAGE_ERROR);
        assertThat(result.err()).contains("No such file");
    }

    private static void throwSome() {
        for (int i = 0; i < 3; i++) {
            try {
                throw new IllegalArgumentException("on purpose");
            } catch (IllegalArgumentException e) {
                sink = e;
            }
        }
    }

    record Result(int exitCode, String out, String err) {}

    static Result run(String... args) {
        var out = new StringWriter();
        var err = new StringWriter();
        var cli = Main.commandLine();
        cli.setOut(new PrintWriter(out));
        cli.setErr(new PrintWriter(err));
        int code = cli.execute(args);
        return new Result(code, out.toString(), err.toString());
    }
}
