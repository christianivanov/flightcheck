package io.github.christianivanov.flightcheck.junit;

import java.util.List;
import java.util.Set;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.TestIdentifier;

/**
 * Names tests the way reports show them: {@code OrderServiceTest.placesAnOrder}, with
 * {@code [n]} for each invocation of a parameterized, repeated or dynamic test, as in
 * {@code PriceTest.rounds[2]}.
 */
final class TestNames {

    /** Unique id segments of what declares a test method in JUnit Jupiter. */
    private static final Set<String> METHOD_SEGMENTS = Set.of("method", "test-template", "test-factory");

    private TestNames() {}

    static String of(TestIdentifier identifier) {
        if (!(identifier.getSource().orElse(null) instanceof MethodSource method)) {
            return identifier.getDisplayName();
        }
        var name =
                new StringBuilder(simpleName(method.getClassName())).append('.').append(method.getMethodName());
        for (String invocation : invocations(identifier.getUniqueIdObject())) {
            name.append('[').append(invocation).append(']');
        }
        return name.toString();
    }

    /** {@code com.acme.OrderServiceTest$WhenEmpty} to {@code OrderServiceTest$WhenEmpty}. */
    private static String simpleName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }

    /** The invocation numbers below the method, {@code [test-template-invocation:#2]} giving {@code 2}. */
    private static List<String> invocations(UniqueId uniqueId) {
        var segments = uniqueId.getSegments();
        int method = -1;
        for (int i = 0; i < segments.size(); i++) {
            if (METHOD_SEGMENTS.contains(segments.get(i).getType())) {
                method = i;
            }
        }
        if (method < 0) {
            return List.of();
        }
        return segments.subList(method + 1, segments.size()).stream()
                .map(segment -> segment.getValue().replace("#", ""))
                .toList();
    }
}
