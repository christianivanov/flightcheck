package com.acme.matchday;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface FixtureRepository extends JpaRepository<Fixture, Long> {

    @Query("select f from Fixture f join fetch f.odds where f.league = :league order by f.kickOff")
    List<Fixture> findUpcoming(String league);
}
