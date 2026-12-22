package com.acme.matchday;

import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Reads the amount a customer typed into the bet slip. */
@Component
public class StakeParser {

    /** The amount, or empty when the text is not one. */
    public Optional<BigDecimal> parse(String text) {
        try {
            var amount = new BigDecimal(text);
            boolean valid = amount.signum() >= 0 && amount.scale() <= 2;
            return valid ? Optional.of(amount) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
