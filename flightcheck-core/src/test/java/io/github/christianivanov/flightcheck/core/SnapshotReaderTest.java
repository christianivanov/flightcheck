package io.github.christianivanov.flightcheck.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.github.christianivanov.flightcheck.api.Flightcheck;
import io.github.christianivanov.flightcheck.core.fixture.Workloads;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.util.Map;
import jdk.jfr.Recording;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Records synthetic workloads with the bundled settings and checks that the snapshot reflects
 * exactly what the workload did.
 */
class SnapshotReaderTest {

    private static final AppPackages APP = AppPackages.parse(Workloads.class.getPackageName());
    private static final String SCENARIO = "synthetic";

    @TempDir
    Path tmp;

    @FunctionalInterface
    interface Work {
        void run() throws Exception;
    }

    @Test
    void countsExceptionsPerIterationOnTheMethodThatThrowsThem() throws Exception {
        var snapshot = record(20, () -> Workloads.throwAndCatch(10));

        assertThat(snapshot.meta().iterations()).isEqualTo(20);
        assertThat(snapshot.meta().normalization()).isEqualTo(Normalization.PER_ITERATION);
        assertThat(snapshot.meta().scenarios()).containsExactly(SCENARIO);
        assertThat(snapshot.frame(MetricId.EXCEPTIONS, frame("throwAndCatch"))).isEqualTo(10.0);
        assertThat(snapshot.global(MetricId.EXCEPTIONS))
                .hasValueSatisfying(v -> assertThat(v).isGreaterThanOrEqualTo(10.0));
    }

    @Test
    void estimatesAllocatedBytesPerIteration() throws Exception {
        int chunks = 64;
        int chunkBytes = 16 * 1024;
        var snapshot = record(200, () -> Workloads.allocate(chunks, chunkBytes));

        double expected = (double) chunks * chunkBytes;
        assertThat(snapshot.frame(MetricId.ALLOC_BYTES, frame("allocate")))
                .isCloseTo(expected, within(expected * 0.05));
        assertThat(snapshot.leaves().get(MetricId.ALLOC_BYTES)).containsKey(frame("allocate"));
    }

    @Test
    void ignoresAllocationsMadeBeforeTheRecordingStarted() throws Exception {
        Workloads.allocateOutsideIterations(8_192, 16 * 1024); // 128 MiB, like a warm-up

        // The JVM samples about once per TLAB (~0.5 MiB), so the total must span many TLABs.
        var snapshot = record(400, () -> Workloads.allocate(64, 1024));

        double expected = 64 * 1024;
        assertThat(snapshot.frame(MetricId.ALLOC_BYTES, frame("allocate")))
                .isCloseTo(expected, within(expected * 0.05));
    }

    @Test
    void leavesOutWhatHappensBeforeTheFirstIteration() throws Exception {
        var file = tmp.resolve("window.jfr");
        try (var recording = new Recording(Flightcheck.configuration())) {
            recording.start();
            Workloads.allocateOutsideIterations(2_000, 16 * 1024);
            iterate(50, () -> Workloads.allocate(16, 1024));
            recording.stop();
            recording.dump(file);
        }

        var snapshot = new SnapshotReader(APP).read(file);

        assertThat(snapshot.frames(MetricId.ALLOC_BYTES)).doesNotContainKey(frame("allocateOutsideIterations"));
    }

    @Test
    void countsFileOperationsAndBytes() throws Exception {
        var target = tmp.resolve("out.bin");
        var snapshot = record(10, () -> Workloads.writeFile(target, 5));

        assertThat(snapshot.frame(MetricId.FILE_OPS, frame("writeFile"))).isEqualTo(5.0);
        assertThat(snapshot.frame(MetricId.FILE_BYTES, frame("writeFile"))).isEqualTo(20.0);
    }

    @Test
    void leavesOutTheFileReadsOfClassLoading() throws Exception {
        var snapshot = record(10, Workloads::loadClassFromDisk);

        assertThat(snapshot.frames(MetricId.FILE_OPS)).doesNotContainKey(frame("loadClassFromDisk"));
        assertThat(snapshot.frames(MetricId.FILE_BYTES)).doesNotContainKey(frame("loadClassFromDisk"));
    }

    @Test
    void countsSocketOperations() throws Exception {
        try (var server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            var drain = Thread.ofPlatform().daemon().start(() -> drain(server));
            try (var client = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort())) {
                var out = client.getOutputStream();
                var snapshot = record(10, () -> Workloads.sendOverSocket(out, 3));

                assertThat(snapshot.frame(MetricId.SOCKET_OPS, frame("sendOverSocket")))
                        .isEqualTo(3.0);
                assertThat(snapshot.frame(MetricId.SOCKET_BYTES, frame("sendOverSocket")))
                        .isEqualTo(3.0);
                assertThat(snapshot.leaves().get(MetricId.SOCKET_OPS).get(frame("sendOverSocket")))
                        .satisfies(leaf -> assertThat(leaf.packageName()).doesNotStartWith("jdk.internal.event"));
            }
            drain.join(1_000);
        }
    }

    @Test
    void measuresMonitorContention() throws Exception {
        var snapshot = record(5, () -> Workloads.contendedMonitor(20));

        assertThat(snapshot.frame(MetricId.MONITOR_BLOCKED_NANOS, frame("contendedMonitor")))
                .isGreaterThan(5e6);
    }

    @Test
    void measuresParkingOnJavaUtilConcurrentLocks() throws Exception {
        var snapshot = record(5, () -> Workloads.contendedLock(20));

        assertThat(snapshot.frame(MetricId.PARK_NANOS, frame("contendedLock"))).isGreaterThan(5e6);
    }

    @Test
    void fallsBackToPerSecondWithoutIterationMarkers() throws Exception {
        var file = tmp.resolve("no-markers.jfr");
        try (var recording = new Recording(Flightcheck.configuration())) {
            recording.start();
            Workloads.throwAndCatch(10);
            Thread.sleep(50);
            recording.stop();
            recording.dump(file);
        }

        var snapshot = new SnapshotReader(APP).read(file);

        assertThat(snapshot.meta().normalization()).isEqualTo(Normalization.PER_SECOND);
        assertThat(snapshot.meta().iterations()).isZero();
        assertThat(snapshot.meta().scenarios()).isEmpty();
        assertThat(snapshot.meta().measured()).isPositive();
    }

    @Test
    void reportsMetricsWhoseEventsWereDisabledAsMissing() throws Exception {
        var file = tmp.resolve("allocation-only.jfr");
        try (var recording = new Recording()) {
            recording.enable("jdk.ActiveSetting");
            recording.enable(Flightcheck.ITERATION_EVENT);
            recording.enable("jdk.ObjectAllocationSample").withStackTrace();
            recording.start();
            iterate(10, () -> Workloads.allocate(4, 1024));
            recording.stop();
            recording.dump(file);
        }

        var snapshot = new SnapshotReader(APP).read(file);

        assertThat(snapshot.measures(MetricId.ALLOC_BYTES)).isTrue();
        assertThat(snapshot.measures(MetricId.EXCEPTIONS)).isFalse();
        assertThat(snapshot.global(MetricId.EXCEPTIONS)).isEmpty();
    }

    @Test
    void recordsTheJvmVersion() throws Exception {
        var snapshot = record(1, () -> Workloads.allocate(1, 16));

        assertThat(snapshot.meta().jvmVersion()).isNotBlank();
    }

    @Test
    void withoutAppPackagesAttributesToTheFirstFrameOutsideTheJdk() throws Exception {
        var file = recordToFile(5, () -> Workloads.throwAndCatch(2));

        var snapshot = new SnapshotReader(AppPackages.any()).read(file);

        assertThat(snapshot.frames(MetricId.EXCEPTIONS)).containsEntry(frame("throwAndCatch"), 2.0);
    }

    // ---------------------------------------------------------------- helpers

    private MetricSnapshot record(int iterations, Work work) throws Exception {
        return new SnapshotReader(APP).read(recordToFile(iterations, work));
    }

    private Path recordToFile(int iterations, Work work) throws Exception {
        var file = tmp.resolve("recording-" + System.nanoTime() + ".jfr");
        try (var recording = new Recording(Flightcheck.configuration())) {
            recording.start();
            iterate(iterations, work);
            recording.stop();
            recording.dump(file);
        }
        return file;
    }

    private static void iterate(int iterations, Work work) throws Exception {
        for (int i = 0; i < iterations; i++) {
            try (var it = Flightcheck.iteration(SCENARIO)) {
                work.run();
            }
        }
    }

    private static FrameKey frame(String method) {
        return frames().entrySet().stream()
                .filter(e -> e.getKey().equals(method))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElseThrow();
    }

    private static Map<String, FrameKey> frames() {
        String owner = Workloads.class.getName();
        return Map.of(
                "allocate", new FrameKey(owner, "allocate", "(II)V"),
                "allocateOutsideIterations", new FrameKey(owner, "allocateOutsideIterations", "(II)V"),
                "throwAndCatch", new FrameKey(owner, "throwAndCatch", "(I)I"),
                "writeFile", new FrameKey(owner, "writeFile", "(Ljava/nio/file/Path;I)V"),
                "loadClassFromDisk", new FrameKey(owner, "loadClassFromDisk", "()V"),
                "sendOverSocket", new FrameKey(owner, "sendOverSocket", "(Ljava/io/OutputStream;I)V"),
                "contendedMonitor", new FrameKey(owner, "contendedMonitor", "(J)V"),
                "contendedLock", new FrameKey(owner, "contendedLock", "(J)V"));
    }

    private static void drain(ServerSocket server) {
        try (var socket = server.accept();
                var in = socket.getInputStream()) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
        } catch (IOException ignored) {
            // The test closed the connection.
        }
    }
}
