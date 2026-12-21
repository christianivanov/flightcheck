package io.github.christianivanov.flightcheck.cli;

import io.github.christianivanov.flightcheck.report.ExitCode;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/** {@code flightcheck}: the command line entry point. */
@Command(
        name = "flightcheck",
        mixinStandardHelpOptions = true,
        versionProvider = Main.Version.class,
        description = "Catches performance regressions in Java pull requests, using JDK Flight Recorder.",
        subcommands = {RunCommand.class, CompareCommand.class, SnapshotCommand.class, CommandLine.HelpCommand.class},
        exitCodeListHeading = "%nExit codes:%n",
        exitCodeList = {
            "0:No regression at or above --fail-on.",
            "1:A regression at or above --fail-on.",
            "2:Invalid usage.",
            "3:Some scenario had too few runs to compare.",
            "4:Unexpected error, such as an unreadable recording."
        })
public final class Main {

    /** Exit code for invalid usage; picocli's default, documented in the README. */
    static final int USAGE_ERROR = CommandLine.ExitCode.USAGE;

    public static void main(String[] args) {
        System.exit(commandLine().execute(args));
    }

    static CommandLine commandLine() {
        return new CommandLine(new Main())
                .setCaseInsensitiveEnumValuesAllowed(true)
                .setExecutionExceptionHandler((exception, commandLine, parseResult) -> {
                    // picocli's default would exit with 1, which means "regression" to CI.
                    commandLine.getErr().println("flightcheck: " + exception.getMessage());
                    return ExitCode.ERROR;
                });
    }

    /** The version from the jar manifest, {@code dev} when run from classes. */
    static String version() {
        String version = Main.class.getPackage().getImplementationVersion();
        return version == null ? "dev" : version;
    }

    static final class Version implements CommandLine.IVersionProvider {
        @Override
        public String[] getVersion() {
            return new String[] {"flightcheck " + version()};
        }
    }
}
