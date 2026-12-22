package io.github.christianivanov.flightcheck.core.fixture;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Synthetic "application code" for the reader tests. Its package is configured as the
 * application package, so these methods are the frames events get attributed to.
 */
public final class Workloads {

    /** Keeps allocations observable, so the JIT cannot remove them. */
    public static volatile Object sink;

    private static final Object MONITOR = new Object();
    private static final ReentrantLock LOCK = new ReentrantLock();

    private Workloads() {}

    public static void allocate(int chunks, int chunkBytes) {
        for (int i = 0; i < chunks; i++) {
            sink = new byte[chunkBytes];
        }
    }

    public static void allocateOutsideIterations(int chunks, int chunkBytes) {
        for (int i = 0; i < chunks; i++) {
            sink = new byte[chunkBytes];
        }
    }

    public static int throwAndCatch(int times) {
        int caught = 0;
        for (int i = 0; i < times; i++) {
            try {
                throw new IllegalStateException("flow control, on purpose");
            } catch (IllegalStateException e) {
                caught++;
            }
        }
        return caught;
    }

    public static void writeFile(Path file, int writes) {
        try (OutputStream out = new FileOutputStream(file.toFile())) {
            for (int i = 0; i < writes; i++) {
                out.write(new byte[] {1, 2, 3, 4});
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Loads this class again from disk, in a class loader that has not seen it yet. */
    public static void loadClassFromDisk() throws Exception {
        URL testClasses = Workloads.class.getProtectionDomain().getCodeSource().getLocation();
        try (var loader = new URLClassLoader(new URL[] {testClasses}, ClassLoader.getPlatformClassLoader())) {
            sink = loader.loadClass(Workloads.class.getName());
        }
    }

    public static void sendOverSocket(OutputStream socket, int writes) {
        try {
            for (int i = 0; i < writes; i++) {
                socket.write(new byte[] {42});
                socket.flush();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Blocks on a monitor that another thread holds for {@code holdMillis}. */
    public static void contendedMonitor(long holdMillis) throws InterruptedException {
        var held = new CountDownLatch(1);
        var holder = Thread.ofPlatform().start(() -> {
            synchronized (MONITOR) {
                held.countDown();
                sleep(holdMillis);
            }
        });
        held.await();
        synchronized (MONITOR) {
            sink = MONITOR;
        }
        holder.join();
    }

    /** Parks on a lock that another thread holds for {@code holdMillis}. */
    public static void contendedLock(long holdMillis) throws InterruptedException {
        var held = new CountDownLatch(1);
        var holder = Thread.ofPlatform().start(() -> {
            LOCK.lock();
            try {
                held.countDown();
                sleep(holdMillis);
            } finally {
                LOCK.unlock();
            }
        });
        held.await();
        LOCK.lock();
        LOCK.unlock();
        holder.join();
    }

    private static void sleep(long millis) {
        try {
            TimeUnit.MILLISECONDS.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
