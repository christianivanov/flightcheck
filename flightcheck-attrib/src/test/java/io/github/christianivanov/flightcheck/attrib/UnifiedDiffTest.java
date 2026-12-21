package io.github.christianivanov.flightcheck.attrib;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class UnifiedDiffTest {

    private static final String DIFF = """
            diff --git a/src/main/java/com/acme/OrderMapper.java b/src/main/java/com/acme/OrderMapper.java
            index 1111111..2222222 100644
            --- a/src/main/java/com/acme/OrderMapper.java
            +++ b/src/main/java/com/acme/OrderMapper.java
            @@ -10,5 +10,6 @@ public class OrderMapper {
                 OrderDto toDto(Order order) {
            -        String total = format(order.total());
            +        String total = "";
            +        for (var line : order.lines()) total += line.amount();
                     return new OrderDto(order.id(), total);
                 }
             \s
            @@ -40,3 +41,2 @@ public class OrderMapper {
                 int unchanged() {
            -        return 1;
                 }
            diff --git a/README.md b/README.md
            deleted file mode 100644
            --- a/README.md
            +++ /dev/null
            @@ -1 +0,0 @@
            -hello
            diff --git a/src/main/java/com/acme/NewThing.java b/src/main/java/com/acme/NewThing.java
            new file mode 100644
            --- /dev/null
            +++ b/src/main/java/com/acme/NewThing.java
            @@ -0,0 +1,2 @@
            +package com.acme;
            +class NewThing {}
            """;

    @Test
    void tracksAddedLinesAndRemovalsInNewFileNumbers() {
        var change = UnifiedDiff.parse(DIFF)
                .file("src/main/java/com/acme/OrderMapper.java")
                .orElseThrow();

        assertThat(change.added()).containsExactly(11, 12);
        assertThat(change.deletions()).containsExactly(11, 42);
        assertThat(change.hunks()).hasSize(2);
        assertThat(change.hunks().getFirst().newStart()).isEqualTo(10);
        assertThat(change.hunks().getFirst().lines()).hasSize(7);
    }

    @Test
    void aHunkHeaderWithWrongCountsDoesNotSwallowTheNextHunk() {
        String miscounted = DIFF.replace("@@ -10,5 +10,6 @@", "@@ -10,9 +10,9 @@");

        var change = UnifiedDiff.parse(miscounted)
                .file("src/main/java/com/acme/OrderMapper.java")
                .orElseThrow();

        assertThat(change.hunks()).hasSize(2);
    }

    @Test
    void knowsWhichLineRangesWereTouched() {
        var change = UnifiedDiff.parse(DIFF)
                .file("src/main/java/com/acme/OrderMapper.java")
                .orElseThrow();

        assertThat(change.touches(10, 14)).as("toDto").isTrue();
        assertThat(change.touches(41, 43))
                .as("unchanged(): its body lost a line")
                .isTrue();
        assertThat(change.touches(20, 30)).isFalse();
        assertThat(change.touches(42, 50))
                .as("a removal right before a range belongs to what precedes it")
                .isFalse();
    }

    @Test
    void includesNewFilesAndLeavesOutDeletedOnes() {
        var diff = UnifiedDiff.parse(DIFF);

        assertThat(diff.files())
                .containsOnlyKeys("src/main/java/com/acme/OrderMapper.java", "src/main/java/com/acme/NewThing.java");
        assertThat(diff.file("src/main/java/com/acme/NewThing.java")
                        .orElseThrow()
                        .added())
                .containsExactly(1, 2);
    }

    @Test
    void anEmptyDiffHasNoFiles() {
        assertThat(UnifiedDiff.parse("").files()).isEmpty();
    }
}
