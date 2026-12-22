package io.github.christianivanov.flightcheck.report;

import java.util.regex.Pattern;

/**
 * Makes text written by an LLM safe to put in a pull request comment. The model reads the pull
 * request's code, so whoever writes that code has a say in the answer: it must not be able to
 * mention people, add links or images, or break out of its paragraph. Inline code stays.
 */
final class PlainText {

    private static final String ZERO_WIDTH_SPACE = "\u200b";
    private static final Pattern MARKDOWN_SYNTAX = Pattern.compile("[\\\\*_\\[\\]!#|~]");

    private PlainText() {}

    static String of(String text) {
        String oneLine = text.strip().replaceAll("\\s+", " ");
        String[] parts = oneLine.split("`", -1);
        boolean balanced = parts.length % 2 == 1;
        if (!balanced) {
            return escape(oneLine.replace("`", "'"));
        }
        // Between an even number of backticks, every second part is inline code.
        var safe = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            boolean code = i % 2 == 1;
            if (!code) {
                safe.append(escape(parts[i]));
            } else if (!parts[i].isBlank()) {
                safe.append('`').append(parts[i]).append('`');
            }
        }
        return safe.toString();
    }

    private static String escape(String text) {
        String withoutHtml = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return MARKDOWN_SYNTAX
                .matcher(withoutHtml)
                .replaceAll(match -> "\\\\" + (match.group().equals("\\") ? "\\\\" : match.group()))
                .replace("@", "@" + ZERO_WIDTH_SPACE)
                .replace("://", ":" + ZERO_WIDTH_SPACE + "//")
                .replace("www.", "www" + ZERO_WIDTH_SPACE + ".");
    }
}
