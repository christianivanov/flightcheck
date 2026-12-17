package io.github.christianivanov.flightcheck.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;

/** {@code flightcheck}: the command line entry point. */
@Command(
        name = "flightcheck",
        mixinStandardHelpOptions = true,
        versionProvider = Main.Version.class,
        description = "Catches performance regressions in Java pull requests, using JDK Flight Recorder.",
        subcommands = {SnapshotCommand.class, CommandLine.HelpCommand.class})
public final class Main {

    /** Exit code for invalid usage; picocli's default, documented in the README. */
    static final int USAGE_ERROR = CommandLine.ExitCode.USAGE;

    public static void main(String[] args) {
        System.exit(commandLine().execute(args));
    }

    static CommandLine commandLine() {
        return new CommandLine(new Main()).setCaseInsensitiveEnumValuesAllowed(true);
    }

    static final class Version implements CommandLine.IVersionProvider {
        @Override
        public String[] getVersion() {
            String version = Main.class.getPackage().getImplementationVersion();
            return new String[] {"flightcheck " + (version == null ? "dev" : version)};
        }
    }
}
