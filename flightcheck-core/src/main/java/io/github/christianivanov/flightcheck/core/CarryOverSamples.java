package io.github.christianivanov.flightcheck.core;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import jdk.jfr.consumer.RecordedEvent;

/**
 * Allocation samples whose weight covers allocation from before the recording started (see
 * {@link SnapshotReader}): each thread's chronologically first sample, and any sample stamped
 * before the start, which JDK 25 writes into the first recording of a JVM.
 */
final class CarryOverSamples {

    private final Map<Long, Instant> firstSampleToSkip;
    private final Instant recordingStart;

    CarryOverSamples(RecordingHeader header) {
        this.firstSampleToSkip = new HashMap<>(header.carryOverSamples());
        this.recordingStart = header.recordingStart();
    }

    /** Whether {@code event} carries allocation from before the recording, and must be dropped. */
    boolean isCarryOver(RecordedEvent event) {
        if (!event.getEventType().getName().equals("jdk.ObjectAllocationSample")) {
            return false;
        }
        if (event.getStartTime().isBefore(recordingStart)) {
            return true;
        }
        var thread = event.getThread();
        // Each thread's first sample is skipped once, even if another sample has the same time.
        return thread != null && firstSampleToSkip.remove(thread.getId(), event.getStartTime());
    }
}
