package io.github.christianivanov.flightcheck.report;

import java.util.List;
import java.util.Optional;

/**
 * A likely cause for one or more findings, and a way to fix it, written by an LLM.
 *
 * @param findingIds    the findings it explains, such as {@code F2}
 * @param cause         what in the change probably caused them
 * @param suggestion    what to do about it
 * @param codeReference the part of the diff it blames, as {@code CodeHunk#reference} names it
 */
public record Explanation(List<String> findingIds, String cause, String suggestion, Optional<String> codeReference) {

    public Explanation {
        findingIds = List.copyOf(findingIds);
    }
}
