package io.github.christianivanov.flightcheck.api;

/**
 * An iteration in progress. Closing it records the iteration; closing it again does nothing.
 *
 * @see Flightcheck#iteration(String)
 */
public final class Iteration implements AutoCloseable {

    private final IterationEvent event;
    private boolean closed;

    Iteration(String scenario) {
        event = new IterationEvent();
        event.scenario = scenario;
        event.begin();
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            event.commit();
        }
    }
}
