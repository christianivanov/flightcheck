package com.acme.matchday;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface FixtureRepository extends JpaRepository<Fixture, Long> {

    List<Fixture> findByLeagueOrderByKickOff(String league);
}
