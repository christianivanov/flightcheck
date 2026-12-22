package com.acme.matchday;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import java.time.LocalDateTime;
import java.util.List;

/** A match between two teams. */
@Entity
public class Fixture {

    @Id
    private Long id;

    private String league;
    private String homeTeam;
    private String awayTeam;
    private LocalDateTime kickOff;

    @OneToMany(mappedBy = "fixture")
    @OrderBy("id")
    private List<Odds> odds;

    protected Fixture() {}

    public Long getId() {
        return id;
    }

    public String getLeague() {
        return league;
    }

    public String getHomeTeam() {
        return homeTeam;
    }

    public String getAwayTeam() {
        return awayTeam;
    }

    public LocalDateTime getKickOff() {
        return kickOff;
    }

    public List<Odds> getOdds() {
        return odds;
    }
}
