package com.acme.matchday;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Reads the amount a customer typed into the bet slip. */
@Component
public class StakeParser {

    private static final Pattern AMOUNT = Pattern.compile("\\d{1,6}(\\.\\d{1,2})?");

    /** The amount, or empty when the text is not one. */
    public Optional<BigDecimal> parse(String text) {
        if (!AMOUNT.matcher(text).matches()) {
            return Optional.empty();
        }
        return Optional.of(new BigDecimal(text));
    }
}
