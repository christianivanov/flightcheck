package io.github.christianivanov.flightcheck.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AppPackagesTest {

    @Test
    void matchesConfiguredPackagesAndTheirSubPackagesOnly() {
        var app = AppPackages.parse(" com.acme , org.shop. ");

        assertThat(app.prefixes()).containsExactly("com.acme", "org.shop");
        assertThat(app.contains("com.acme.OrderMapper")).isTrue();
        assertThat(app.contains("com.acme.web.Controller$Inner")).isTrue();
        assertThat(app.contains("com.acmex.Other")).isFalse();
        assertThat(app.contains("java.util.ArrayList")).isFalse();
    }

    @Test
    void withoutPackagesEverythingOutsideTheJdkCounts() {
        var app = AppPackages.any();

        assertThat(app.isConfigured()).isFalse();
        assertThat(app.contains("org.springframework.web.Servlet")).isTrue();
        assertThat(app.contains("java.lang.String")).isFalse();
        assertThat(app.contains("jdk.internal.misc.Unsafe")).isFalse();
        assertThat(app.contains("sun.nio.ch.SocketImpl")).isFalse();
    }
}
