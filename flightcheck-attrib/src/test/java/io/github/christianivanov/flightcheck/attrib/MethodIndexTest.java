package io.github.christianivanov.flightcheck.attrib;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.christianivanov.flightcheck.core.FrameKey;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MethodIndexTest {

    private static final String SOURCE = """
            package com.acme;

            import java.util.List;

            public class Pricing {

                static final Pricing DEFAULT;

                static {
                    DEFAULT = new Pricing(1);
                }

                private final int factor;

                Pricing(int factor) {
                    this.factor = factor;
                }

                int price(int amount) {
                    return amount * factor;
                }

                int price(String amount) {
                    return price(Integer.parseInt(amount));
                }

                long total(List<Integer> amounts, int... extra) {
                    return amounts.stream().mapToLong(a -> price(a)).sum();
                }

                record Line(int amount) {
                    int doubled() {
                        return amount * 2;
                    }
                }
            }
            """;

    @TempDir
    Path tmp;

    private MethodIndex index;

    @BeforeEach
    void parse() throws Exception {
        Path file = tmp.resolve("Pricing.java");
        Files.writeString(file, SOURCE);
        index = MethodIndex.of(List.of(file));
    }

    @Test
    void picksOverloadsByParameterTypes() {
        assertThat(index.find(new FrameKey("com.acme.Pricing", "price", "(I)I")))
                .hasValueSatisfying(m -> assertThat(m.startLine()).isEqualTo(19));
        assertThat(index.find(new FrameKey("com.acme.Pricing", "price", "(Ljava/lang/String;)I")))
                .hasValueSatisfying(m -> assertThat(m.startLine()).isEqualTo(23));
    }

    @Test
    void mapsLambdasConstructorsAndStaticInitializers() {
        assertThat(index.find(new FrameKey("com.acme.Pricing", "lambda$total$0", "(Ljava/lang/Integer;)J")))
                .hasValueSatisfying(m -> assertThat(m.name()).isEqualTo("total"));
        assertThat(index.find(new FrameKey("com.acme.Pricing", "<init>", "(I)V")))
                .hasValueSatisfying(m -> assertThat(m.startLine()).isEqualTo(15));
        assertThat(index.find(new FrameKey("com.acme.Pricing", "<clinit>", "()V")))
                .hasValueSatisfying(m -> assertThat(m.startLine()).isEqualTo(9));
    }

    @Test
    void findsMethodsOfNestedTypesByBinaryName() {
        assertThat(index.find(new FrameKey("com.acme.Pricing$Line", "doubled", "()I")))
                .hasValueSatisfying(m -> assertThat(m.endLine()).isEqualTo(34));
    }

    @Test
    void readsJvmDescriptors() {
        assertThat(MethodIndex.descriptorTypes("(Ljava/util/List;[IJLcom/acme/Outer$Inner;)V"))
                .containsExactly("List", "int[]", "long", "Inner");
        assertThat(MethodIndex.descriptorTypes("()V")).isEmpty();
        assertThat(MethodIndex.descriptorTypes("([[Ljava/lang/String;ZD)[I"))
                .containsExactly("String[][]", "boolean", "double");
        assertThat(MethodIndex.descriptorTypes("")).isEmpty();
    }

    @Test
    void readsSourcesThatAreNotUtf8() throws Exception {
        Path file = tmp.resolve("Greeting.java");
        String source = """
                package com.acme;

                class Greeting {
                    String hello() {
                        return "¡Hola, señor!";
                    }
                }
                """;
        Files.writeString(file, source, StandardCharsets.ISO_8859_1);

        var latin1Index = MethodIndex.of(List.of(file));

        assertThat(latin1Index.find(new FrameKey("com.acme.Greeting", "hello", "()Ljava/lang/String;")))
                .hasValueSatisfying(m -> assertThat(m.startLine()).isEqualTo(4));
    }

    @Test
    void unknownFramesAreNotFound() {
        assertThat(index.find(new FrameKey("com.acme.Other", "price", "(I)I"))).isEmpty();
    }
}
