package io.github.christianivanov.flightcheck.cli.app;

/** Stand-in application code: one version per side of the comparison. */
public final class Checkout {

    public static volatile Object sink;

    private Checkout() {
    }

    /** main: validates with a check. */
    public static void validateWithCheck(String code) {
        sink = code.isEmpty() ? null : code;
    }

    /** The pull request: validates with exceptions as control flow. */
    public static void validateWithExceptions(String code) {
        for (int i = 0; i < 3; i++) {
            try {
                Integer.parseInt(code);
            } catch (NumberFormatException e) {
                sink = e;
            }
        }
    }
}
