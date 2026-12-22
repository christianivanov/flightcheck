package io.github.christianivanov.flightcheck.report;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PlainTextTest {

    @Test
    void keepsProseAndInlineCode() {
        assertThat(PlainText.of("Use `List<Order>` in `find_all`, it's (almost) free."))
                .isEqualTo("Use `List<Order>` in `find_all`, it's (almost) free.");
    }

    @Test
    void cannotMentionPeopleOrAddLinksImagesOrHtml() {
        assertThat(PlainText.of("@octocat")).doesNotContain("@octocat");
        assertThat(PlainText.of("https://evil.example www.evil.example"))
                .doesNotContain("https://")
                .doesNotContain("www.");
        assertThat(PlainText.of("![x](y) <img src=z>")).isEqualTo("\\!\\[x\\](y) &lt;img src=z&gt;");
    }

    @Test
    void cannotLeaveItsParagraph() {
        assertThat(PlainText.of("One.\n\n## Approved\n")).isEqualTo("One. \\#\\# Approved");
    }

    @Test
    void anUnclosedBacktickDoesNotSwallowTheRest() {
        assertThat(PlainText.of("a `b <i>")).isEqualTo("a 'b &lt;i&gt;");
    }
}
