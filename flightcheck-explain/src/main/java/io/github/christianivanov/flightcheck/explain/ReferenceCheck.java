package io.github.christianivanov.flightcheck.explain;

import io.github.christianivanov.flightcheck.report.Explanation;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks that an explanation only refers to things the LLM was shown. A model can sound sure about
 * a method or a figure it made up, so an explanation that does is not published at all.
 */
final class ReferenceCheck {

    private static final Pattern INLINE_CODE = Pattern.compile("`([^`]*)`");

    /** {@code OrderMapper.toDto}, with or without parentheses. */
    private static final Pattern METHOD = Pattern.compile("[A-Z]\\w*\\.[a-z]\\w*(?=\\(|$)");

    /** Measurements: {@code 204}, {@code 38.7}, {@code 5 %}. A lone digit, as in "N+1", is not one. */
    private static final Pattern FIGURE = Pattern.compile("\\d+[.,]\\d+|\\d{2,}|\\d(?=\\s?%)");

    private final Prompt prompt;

    ReferenceCheck(Prompt prompt) {
        this.prompt = prompt;
    }

    boolean passes(Explanation explanation) {
        return !explanation.findingIds().isEmpty()
                && prompt.findingIds().containsAll(explanation.findingIds())
                && explanation.codeReference().map(prompt.hunks()::contains).orElse(true)
                && namesOnlyKnownMethods(explanation.cause())
                && quotesOnlyKnownFigures(explanation.cause())
                && quotesOnlyKnownFigures(explanation.suggestion());
    }

    /** For the cause only: a suggestion may well name a method that does not exist yet. */
    private boolean namesOnlyKnownMethods(String text) {
        return INLINE_CODE
                .matcher(text)
                .results()
                .map(code -> METHOD.matcher(code.group(1)))
                .filter(Matcher::lookingAt)
                .allMatch(method -> prompt.text().contains(method.group()));
    }

    /** Figures inside code are values to use, such as a batch size, not measurements. */
    private boolean quotesOnlyKnownFigures(String text) {
        String prose = INLINE_CODE.matcher(text).replaceAll("");
        return FIGURE.matcher(prose).results().allMatch(figure -> isInPrompt(figure.group()));
    }

    private boolean isInPrompt(String figure) {
        return Pattern.compile("(?<![\\d.,])" + Pattern.quote(figure) + "(?![\\d]|[.,]\\d)")
                .matcher(prompt.text())
                .find();
    }
}
