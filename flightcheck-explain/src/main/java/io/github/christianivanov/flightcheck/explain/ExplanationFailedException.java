package io.github.christianivanov.flightcheck.explain;

/** The LLM could not be reached, or did not answer the question. The report does without it. */
public final class ExplanationFailedException extends Exception {

    private static final long serialVersionUID = 1L;

    ExplanationFailedException(String message) {
        super(message);
    }

    ExplanationFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
