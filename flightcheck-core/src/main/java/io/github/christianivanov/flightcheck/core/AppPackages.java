package io.github.christianivanov.flightcheck.core;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The packages that make up the application under test. The first stack frame in one of them is
 * the frame an event is attributed to: {@code OrderMapper.toDto}, not {@code Arrays.copyOf}.
 *
 * <p>With no packages configured, any class outside the JDK counts as application code. That
 * includes libraries and frameworks, so configuring the packages gives far sharper reports.
 *
 * <p>Classes generated at run time never count, although frameworks put them in the application's
 * own packages: nobody can fix {@code $Proxy147.findUpcoming}, and the number changes from one run
 * to the next. The event goes to the application code that called the proxy.
 *
 * @param prefixes package names such as {@code com.acme}; sub-packages are included
 */
public record AppPackages(List<String> prefixes) {

    private static final List<String> JDK_PREFIXES = List.of("java.", "javax.", "jdk.", "sun.", "com.sun.");

    /** Names given by JDK proxies, Spring's CGLIB, Hibernate, Byte Buddy and Mockito. */
    private static final Pattern GENERATED_CLASS =
            Pattern.compile("(^|\\.)\\$Proxy\\d+$|\\$\\$\\w*CGLIB\\$\\$|\\$(HibernateProxy|ByteBuddy|MockitoMock)\\$");

    public AppPackages {
        prefixes = prefixes.stream()
                .map(String::strip)
                .filter(p -> !p.isEmpty())
                .map(p -> p.endsWith(".") ? p.substring(0, p.length() - 1) : p)
                .distinct()
                .toList();
    }

    /** No packages configured: everything outside the JDK is application code. */
    public static AppPackages any() {
        return new AppPackages(List.of());
    }

    /** Parses a comma-separated list such as {@code com.acme,org.example.shop}. */
    public static AppPackages parse(String commaSeparated) {
        return new AppPackages(Arrays.asList(commaSeparated.split(",")));
    }

    public boolean isConfigured() {
        return !prefixes.isEmpty();
    }

    public boolean contains(String className) {
        boolean inPackages = prefixes.isEmpty()
                ? JDK_PREFIXES.stream().noneMatch(className::startsWith)
                : prefixes.stream().anyMatch(p -> className.startsWith(p + "."));
        return inPackages && !GENERATED_CLASS.matcher(className).find();
    }
}
