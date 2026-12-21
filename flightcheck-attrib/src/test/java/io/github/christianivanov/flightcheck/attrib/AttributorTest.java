package io.github.christianivanov.flightcheck.attrib;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.christianivanov.flightcheck.core.FrameKey;
import io.github.christianivanov.flightcheck.core.MetricId;
import io.github.christianivanov.flightcheck.diff.Comparison;
import io.github.christianivanov.flightcheck.diff.DiffConfig;
import io.github.christianivanov.flightcheck.diff.Finding;
import io.github.christianivanov.flightcheck.diff.ScenarioComparison;
import io.github.christianivanov.flightcheck.diff.Severity;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A real git repository: a base commit, a change on top, and the diff git produces. */
class AttributorTest {

    private static final String SOURCES = "src/main/java/com/acme/";

    private static final FrameKey TO_DTO =
            new FrameKey("com.acme.OrderMapper", "toDto", "(Lcom/acme/Order;)Ljava/lang/String;");
    private static final FrameKey FORMAT = new FrameKey("com.acme.Money", "format", "(J)Ljava/lang/String;");
    private static final FrameKey LIST_ORDERS =
            new FrameKey("com.acme.OrderController", "listOrders", "()Ljava/util/List;");
    private static final FrameKey AUDIT = new FrameKey("com.acme.Audit", "record", "(Ljava/lang/String;)V");

    @TempDir
    Path repo;

    private Map<String, Attribution> attributions;

    @BeforeEach
    void commitChangeAndAttribute() throws Exception {
        git("init", "-q");
        write("Order.java", "package com.acme;\n\nrecord Order(long id, long total) {}\n");
        write("Money.java", """
                package com.acme;

                final class Money {
                    static String format(long cents) {
                        return cents / 100 + "." + cents % 100;
                    }
                }
                """);
        write("OrderMapper.java", """
                package com.acme;

                final class OrderMapper {
                    String toDto(Order order) {
                        return order.id() + ":" + Money.format(order.total());
                    }
                }
                """);
        write("OrderController.java", """
                package com.acme;

                import java.util.List;

                final class OrderController {
                    List<String> listOrders() {
                        return List.of(new OrderMapper().toDto(new Order(1, 999)));
                    }
                }
                """);
        write("Audit.java", """
                package com.acme;

                final class Audit {
                    static void record(String event) {
                        System.out.println(event);
                    }
                }
                """);
        git("add", ".");
        git("-c", "user.name=test", "-c", "user.email=test@example.com", "commit", "-q", "-m", "base");

        // The pull request: toDto builds its string differently, and listOrders formats every total again.
        write("OrderMapper.java", """
                package com.acme;

                final class OrderMapper {
                    String toDto(Order order) {
                        String result = "";
                        result += order.id();
                        result += ":" + Money.format(order.total());
                        return result;
                    }
                }
                """);
        write("OrderController.java", """
                package com.acme;

                import java.util.List;

                final class OrderController {
                    List<String> listOrders() {
                        var order = new Order(1, 999);
                        for (int i = 0; i < 10; i++) {
                            Money.format(order.total());
                        }
                        return List.of(new OrderMapper().toDto(order));
                    }
                }
                """);
        String diff = git("diff");

        var comparison = new Comparison(
                List.of(new ScenarioComparison(
                        "Orders.list",
                        ScenarioComparison.Status.COMPARED,
                        5,
                        5,
                        List.of(
                                finding("F1", Optional.empty(), Set.of()),
                                finding("F2", Optional.of(TO_DTO), Set.of(LIST_ORDERS)),
                                finding("F3", Optional.of(FORMAT), Set.of(TO_DTO, LIST_ORDERS)),
                                finding("F4", Optional.of(AUDIT), Set.of())),
                        List.of())),
                DiffConfig.defaults());
        attributions =
                new Attributor(repo, List.of(Path.of("src/main/java")), UnifiedDiff.parse(diff)).attribute(comparison);
    }

    @Test
    void aChangedMethodIsDirect() {
        var attribution = attributions.get("F2");

        assertThat(attribution.kind()).isEqualTo(AttributionKind.DIRECT);
        assertThat(attribution.changedMethods()).containsExactly("OrderMapper.toDto");
        assertThat(attribution.location()).contains(new Attribution.Location(SOURCES + "OrderMapper.java", 4, 9));
        assertThat(attribution.hunks()).singleElement().satisfies(hunk -> {
            assertThat(hunk.diff())
                    .contains("-        return order.id() + \":\" + Money.format(order.total());")
                    .contains("+        result += order.id();");
            assertThat(hunk.reference()).startsWith("hunk:OrderMapper.java:");
        });
    }

    @Test
    void anUnchangedMethodCalledByChangedCodeIsACallee() {
        var attribution = attributions.get("F3");

        assertThat(attribution.kind()).isEqualTo(AttributionKind.CALLEE);
        assertThat(attribution.changedMethods()).containsExactly("OrderController.listOrders", "OrderMapper.toDto");
        assertThat(attribution.location())
                .hasValueSatisfying(l -> assertThat(l.file()).endsWith("Money.java"));
        assertThat(attribution.hunks())
                .hasSize(2)
                .anySatisfy(hunk -> assertThat(hunk.diff()).contains("+            Money.format(order.total());"));
    }

    @Test
    void codeThePullRequestDidNotTouchIsUnattributed() {
        var attribution = attributions.get("F4");

        assertThat(attribution.kind()).isEqualTo(AttributionKind.UNATTRIBUTED);
        assertThat(attribution.changedMethods()).isEmpty();
        assertThat(attribution.hunks()).isEmpty();
    }

    @Test
    void wholeScenarioFindingsHaveNoAttribution() {
        assertThat(attributions).doesNotContainKey("F1");
    }

    private static Finding finding(String id, Optional<FrameKey> frame, Set<FrameKey> callers) {
        return new Finding(
                id,
                "Orders.list",
                Finding.Kind.REGRESSION,
                Severity.WARNING,
                MetricId.ALLOC_BYTES,
                frame,
                Optional.empty(),
                callers,
                List.of(1.0),
                List.of(2.0),
                1,
                2,
                0.01,
                0.02);
    }

    private void write(String file, String content) throws IOException {
        Path path = repo.resolve(SOURCES + file);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }

    private String git(String... args) throws IOException, InterruptedException {
        var command = new java.util.ArrayList<>(List.of("git", "-C", repo.toString()));
        command.addAll(List.of(args));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(output).isZero();
        return output;
    }
}
