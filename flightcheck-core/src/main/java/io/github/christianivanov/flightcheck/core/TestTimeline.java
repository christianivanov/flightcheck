package io.github.christianivanov.flightcheck.core;

import io.github.christianivanov.flightcheck.core.RecordingHeader.TestExecution;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Which test was running at a given moment. */
final class TestTimeline {

    /** Marks an event that has no thread, such as a garbage collection. */
    static final long NO_THREAD = -1;

    private final List<TestExecution> byStart;

    /** For each position in {@link #byStart}, the latest end among it and every execution before it. */
    private final Instant[] latestEndSoFar;

    TestTimeline(List<TestExecution> executions) {
        this.byStart = executions.stream()
                .sorted(Comparator.comparing(TestExecution::start))
                .toList();
        this.latestEndSoFar = new Instant[byStart.size()];
        Instant latest = Instant.MIN;
        for (int i = 0; i < byStart.size(); i++) {
            Instant end = byStart.get(i).end();
            latest = end.isAfter(latest) ? end : latest;
            latestEndSoFar[i] = latest;
        }
    }

    /**
     * The test running at {@code instant}. When several overlap, as in parallel execution, the
     * one running on {@code threadId}; empty when there is none, or no way to choose.
     */
    Optional<String> testAt(Instant instant, long threadId) {
        List<TestExecution> running = runningAt(instant);
        if (running.isEmpty()) {
            return Optional.empty();
        }
        if (allTheSameTest(running)) {
            return Optional.of(running.getFirst().test());
        }
        List<TestExecution> onThread = running.stream()
                .filter(execution -> execution.threadId() == threadId)
                .toList();
        return !onThread.isEmpty() && allTheSameTest(onThread)
                ? Optional.of(onThread.getFirst().test())
                : Optional.empty();
    }

    private List<TestExecution> runningAt(Instant instant) {
        var running = new ArrayList<TestExecution>();
        // Walk back from the last execution that started by then, while one could still be running.
        for (int i = lastStartedBy(instant); i >= 0 && !latestEndSoFar[i].isBefore(instant); i--) {
            if (byStart.get(i).contains(instant)) {
                running.add(byStart.get(i));
            }
        }
        return running;
    }

    /** Index of the last execution that started at or before {@code instant}; -1 if none did. */
    private int lastStartedBy(Instant instant) {
        int low = 0;
        int high = byStart.size() - 1;
        int found = -1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            if (byStart.get(middle).start().isAfter(instant)) {
                high = middle - 1;
            } else {
                found = middle;
                low = middle + 1;
            }
        }
        return found;
    }

    private static boolean allTheSameTest(List<TestExecution> executions) {
        String first = executions.getFirst().test();
        return executions.stream().allMatch(execution -> execution.test().equals(first));
    }
}
