package io.github.christianivanov.flightcheck.attrib;

import java.util.List;
import java.util.Optional;

/**
 * How one finding relates to the pull request's changes.
 *
 * @param kind           direct, through a changed caller, or unrelated
 * @param location       where the finding's method is declared, if it is in the sources
 * @param changedMethods the changed methods that explain the finding: the method itself for
 *                       {@code DIRECT}, its changed callers for {@code CALLEE}
 * @param hunks          the diff of those methods, at most {@value Attributor#MAX_HUNK_LINES} lines each
 */
public record Attribution(
        AttributionKind kind, Optional<Location> location, List<String> changedMethods, List<CodeHunk> hunks) {

    /**
     * A method's place in the sources.
     *
     * @param file      path relative to the repository root
     * @param startLine first line of the declaration
     * @param endLine   last line of the declaration
     */
    public record Location(String file, int startLine, int endLine) {}

    public Attribution {
        changedMethods = List.copyOf(changedMethods);
        hunks = List.copyOf(hunks);
    }
}
