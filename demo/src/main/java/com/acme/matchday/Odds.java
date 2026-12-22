package com.acme.matchday;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;
import java.math.BigDecimal;

/** The price of one outcome of a fixture. */
@Entity
public class Odds {

    public enum Outcome {
        HOME,
        DRAW,
        AWAY
    }

    @Id
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    private Fixture fixture;

    @Enumerated(EnumType.STRING)
    private Outcome outcome;

    private BigDecimal price;

    protected Odds() {}

    public Outcome getOutcome() {
        return outcome;
    }

    public BigDecimal getPrice() {
        return price;
    }
}
