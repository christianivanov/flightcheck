package io.github.christianivanov.flightcheck.core;

import java.util.Comparator;
import java.util.Objects;
import jdk.jfr.consumer.RecordedMethod;

/**
 * Identifies a method in a stack trace.
 *
 * @param className  binary class name, for example {@code com.acme.Order$Line}
 * @param methodName method name, {@code <init>} for constructors
 * @param descriptor JVM method descriptor, for example {@code (Ljava/lang/String;)V}
 */
public record FrameKey(String className, String methodName, String descriptor)
        implements Comparable<FrameKey> {

    private static final Comparator<FrameKey> ORDER = Comparator.comparing(FrameKey::className)
            .thenComparing(FrameKey::methodName)
            .thenComparing(FrameKey::descriptor);

    public FrameKey {
        Objects.requireNonNull(className, "className");
        Objects.requireNonNull(methodName, "methodName");
        Objects.requireNonNull(descriptor, "descriptor");
    }

    static FrameKey of(RecordedMethod method) {
        return new FrameKey(method.getType().getName(), method.getName(), method.getDescriptor());
    }

    /** Class name without its package, for example {@code Order$Line}. */
    public String simpleClassName() {
        return className.substring(className.lastIndexOf('.') + 1);
    }

    /** Package of the class, empty for the default package. */
    public String packageName() {
        int dot = className.lastIndexOf('.');
        return dot < 0 ? "" : className.substring(0, dot);
    }

    /** Short form for reports, for example {@code OrderMapper.toDto}. */
    public String displayName() {
        return simpleClassName() + "." + methodName;
    }

    @Override
    public int compareTo(FrameKey other) {
        return ORDER.compare(this, other);
    }

    @Override
    public String toString() {
        return className + "." + methodName + descriptor;
    }
}
