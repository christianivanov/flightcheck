package io.github.christianivanov.flightcheck.junit;

import io.github.christianivanov.flightcheck.api.Flightcheck;
import java.util.ArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Runs a step a given number of times, on one or more threads. */
final class IterationRunner {

    @FunctionalInterface
    interface Step {
        void run() throws Throwable;
    }

    private final int threads;
    private final boolean virtualThreads;

    IterationRunner(int threads, boolean virtualThreads) {
        this.threads = threads;
        this.virtualThreads = virtualThreads;
    }

    /** Runs {@code step} {@code count} times; with a {@code scenario}, marks each run as an iteration. */
    void run(int count, String scenario, Step step) throws Throwable {
        if (count == 0) {
            return;
        }
        if (threads == 1 && !virtualThreads) {
            // On the test thread itself, so thread-bound state (transactions, MDC) behaves as in a test.
            for (int i = 0; i < count; i++) {
                once(scenario, step);
            }
            return;
        }
        runConcurrently(count, scenario, step);
    }

    private void runConcurrently(int count, String scenario, Step step) throws Throwable {
        var next = new AtomicInteger();
        var failed = new AtomicBoolean();
        var futures = new ArrayList<Future<Void>>();
        try (ExecutorService executor = virtualThreads
                ? Executors.newVirtualThreadPerTaskExecutor()
                : Executors.newFixedThreadPool(threads)) {
            for (int t = 0; t < threads; t++) {
                futures.add(executor.submit(() -> {
                    while (!failed.get() && next.getAndIncrement() < count) {
                        try {
                            once(scenario, step);
                        } catch (Throwable e) {
                            failed.set(true);
                            throw asException(e);
                        }
                    }
                    return null;
                }));
            }
        }
        for (var future : futures) {
            try {
                future.get();
            } catch (ExecutionException e) {
                throw unwrap(e.getCause());
            }
        }
    }

    private static void once(String scenario, Step step) throws Throwable {
        if (scenario == null) {
            step.run();
            return;
        }
        try (var iteration = Flightcheck.iteration(scenario)) {
            step.run();
        }
    }

    /** Callables may only throw exceptions; errors and assertion failures travel wrapped. */
    private static Exception asException(Throwable throwable) {
        return throwable instanceof Exception e ? e : new WrappedThrowable(throwable);
    }

    private static Throwable unwrap(Throwable throwable) {
        return throwable instanceof WrappedThrowable wrapped ? wrapped.getCause() : throwable;
    }

    private static final class WrappedThrowable extends Exception {
        private static final long serialVersionUID = 1L;

        WrappedThrowable(Throwable cause) {
            super(cause);
        }
    }
}
