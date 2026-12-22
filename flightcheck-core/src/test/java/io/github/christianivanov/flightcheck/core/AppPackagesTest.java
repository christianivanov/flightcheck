package io.github.christianivanov.flightcheck.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

    @ParameterizedTest
    @ValueSource(
            strings = {
                "com.acme.$Proxy147",
                "com.acme.FixtureService$$SpringCGLIB$$0",
                "com.acme.FixtureService$$EnhancerBySpringCGLIB$$1f2e3d",
                "com.acme.Fixture$HibernateProxy$a1B2c3",
                "com.acme.Fixture$ByteBuddy$a1B2c3",
                "com.acme.FixtureRepository$MockitoMock$42"
            })
    void classesGeneratedAtRunTimeAreNotApplicationCode(String generatedClass) {
        assertThat(AppPackages.parse("com.acme").contains(generatedClass)).isFalse();
        assertThat(AppPackages.any().contains(generatedClass)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"com.acme.Order$Line", "com.acme.OrdersKt$total$$inlined$map$1", "com.acme.ByteBuddyFactory"})
    void classesWithSimilarNamesInTheSourcesStillCount(String sourceClass) {
        assertThat(AppPackages.parse("com.acme").contains(sourceClass)).isTrue();
    }
}
